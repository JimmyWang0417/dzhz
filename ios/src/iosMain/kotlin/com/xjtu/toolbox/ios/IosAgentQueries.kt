package com.xjtu.toolbox.ios

import com.xjtu.toolbox.agent.APP_GUIDE
import com.xjtu.toolbox.agent.AcademicQueries
import com.xjtu.toolbox.agent.AgentAppSettings
import com.xjtu.toolbox.agent.AgentGradesResult
import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.agent.AgentNoticeQueries
import com.xjtu.toolbox.agent.AttendanceAgentQuery
import com.xjtu.toolbox.agent.CalendarAgentQueries
import com.xjtu.toolbox.agent.CardAgentQuery
import com.xjtu.toolbox.agent.CouponAgentQuery
import com.xjtu.toolbox.agent.FacultyAgentQuery
import com.xjtu.toolbox.agent.LibraryAgentQuery
import com.xjtu.toolbox.agent.LmsAgentQueries
import com.xjtu.toolbox.agent.RoomAgentQueries
import com.xjtu.toolbox.agent.RoomWidget
import com.xjtu.toolbox.agent.ScheduleAgentQueries
import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.agent.SchoolCourseAgentQuery
import com.xjtu.toolbox.agent.TextbookAgentQuery
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.WidgetDisplay
import com.xjtu.toolbox.agent.advisorContactText
import com.xjtu.toolbox.agent.agentGrades
import com.xjtu.toolbox.agent.agentRoomRequest
import com.xjtu.toolbox.agent.argStr
import com.xjtu.toolbox.agent.cachedScheduleLmsLinks
import com.xjtu.toolbox.agent.fitnessAgentQuery
import com.xjtu.toolbox.agent.roomStayText
import com.xjtu.toolbox.agent.systemCalendarNote
import com.xjtu.toolbox.agent.yellowPageAgentQuery
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campus.IosAgentCampus
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.IosPublicHttp
import com.xjtu.toolbox.campus.fetchSchedule
import com.xjtu.toolbox.campus.fitnessScores
import com.xjtu.toolbox.campus.iosFacultySearch
import com.xjtu.toolbox.campus.iosLatestNotices
import com.xjtu.toolbox.campus.iosNotices
import com.xjtu.toolbox.campus.iosSchoolCalendar
import com.xjtu.toolbox.campus.iosYellowPages
import com.xjtu.toolbox.campus.schoolCourses
import com.xjtu.toolbox.campus.timetable
import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.emptyroom.CAMPUS_BUILDINGS
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.emptyroom.RoomStay
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.ensureScheduleCache
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.zyxf.ZyxfAgentQuery
import com.xjtu.toolbox.zyxf.ZyxfTransfer
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject

/** 偏好里记的校区（键名含「校区」的那条）。 */
private fun AgentMemory.preferredCampus(): String? =
    all().firstOrNull { (key, _) -> "校区" in key }?.second?.takeIf { it.isNotBlank() } // l10n-ignore

/** 真实账号的课表读写，工具「查课表」和「加日程」共用。 */
internal class IosAgentSchedule(
    private val workspace: IosWorkspace,
    private val session: IosCampusSession,
    private val campus: IosAgentCampus,
) {
    val timetable: JwxtScheduleSource = session.timetable(interactive = false)

    /** 缺哪学期的课表就静默补哪学期；返回给模型看的原因，null 表示已经就绪。 */
    suspend fun load(term: String?): String? {
        campus.loginProblem(LoginType.JWXT)?.let { return ToolReply.noCache(it) }
        return try {
            ensureScheduleCache(
                workspace.cache, timetable, term,
                studentId = session.accountId,
                isCurrent = workspace::isCurrent,
                fetchCourses = { session.fetchSchedule(timetable, it, userInitiated = false).courses },
                holidays = { workspace.schedule.holidays.peekCached(workspace.cache) },
            )
            null
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure) throw e
            ToolReply.failed("get_schedule", FriendlyError.of(e, "同步课表")) // l10n-ignore
        }
    }

    suspend fun query(name: String, args: JsonObject): ScheduleAgentResult = ScheduleAgentQueries(
        cache = workspace.cache,
        custom = { term -> workspace.schedule.customCourses.getByTerm(session.accountId, term) },
        readHolidays = { workspace.schedule.holidays.peekCached(workspace.cache) },
        changes = campus::scheduleChanges,
        lmsLinks = { cachedScheduleLmsLinks(workspace.cache, session.accountId, workspace::isCurrent) },
        systemCalendarNote = ::calendarNote,
        nextTermNote = { day -> CalendarAgentQueries(workspace.cache, iosSchoolCalendar()).nextTermNote(day) },
        loadMissing = ::load,
    ).query(name, args, examSource = timetable, isOnline = workspace.schedule::isOnline, isCurrent = workspace::isCurrent)

    /** 系统日历里的日程，只有用户在设置里允许小岱读才给。 */
    private suspend fun calendarNote(from: LocalDate, days: Int, term: String, start: LocalDate): String {
        val preferences = IosCalendar.preferences
        if (!preferences.enabled || !preferences.shareWithAgent) return ""
        val (begin, end) = SystemCalendarRules.queryWindow(from, days)
        val events = IosCalendar.events(begin, end)
        if (events.isEmpty()) return ""
        return systemCalendarNote(from, days, start, events, workspace.schedule.customCourses.getByTerm(session.accountId, term))
    }
}

/** 真实账号的查询工具。全部静默取数：登不上就把原因告诉模型，由它转告用户到对应页面登录。 */
internal fun iosAgentQueries(
    workspace: IosWorkspace,
    session: IosCampusSession,
    campus: IosAgentCampus,
    schedule: IosAgentSchedule,
    memory: AgentMemory,
    settings: AgentAppSettings,
): AcademicQueries {
    val cache = workspace.cache
    val current = workspace::isCurrent

    suspend fun site(type: LoginType, read: suspend () -> ScheduleAgentResult): ScheduleAgentResult =
        campus.loginProblem(type)?.let { ScheduleAgentResult(it) } ?: read()

    suspend fun siteText(type: LoginType, read: suspend () -> String): String = campus.loginProblem(type) ?: read()

    val notices = AgentNoticeQueries(
        cache,
        { AgentNoticeQueries.profileSources(workspace.accountType, session.cachedProfile()) },
        { sources, deadline -> iosLatestNotices(sources, deadline) },
        { sources, keyword -> iosNotices.search(sources, keyword) },
    )
    val lms = LmsAgentQueries(campus.lms, cache, storedDues = { LmsDeadlineCache.load(session.accountId) })
    val materials = ZyxfAgentQuery(ZyxfTransfer(IosPublicHttp.client))

    return AcademicQueries(
        schedule = schedule::query,
        grades = { term ->
            campus.loginProblem(LoginType.JWXT)?.let { AgentGradesResult(it) } ?: campus.grades(term)
        },
        calendar = { args -> CalendarAgentQueries(cache, iosSchoolCalendar()).query(args) },
        textbooks = { course, term ->
            ScheduleAgentResult(
                TextbookAgentQuery.load(
                    course, term, cache, session.accountId,
                    source = { schedule.timetable.takeIf { campus.loginProblem(LoginType.JWXT) == null } },
                    isCurrent = current,
                    online = workspace.schedule.isOnline(),
                    unavailable = { campus.loginProblem(LoginType.JWXT) ?: ToolReply.failed("get_textbooks", "unavailable") },
                ),
            )
        },
        notices = notices::query,
        rooms = { args -> rooms(campus.rooms, args, session.accountId, memory.preferredCampus(), session.cachedProfile()?.campusName) },
        yellowPage = { query, category, limit -> yellowPageAgentQuery(iosYellowPages(cache), query, category, limit) },
        schoolCourses = { args ->
            SchoolCourseAgentQuery.search(
                args,
                open = { if (campus.loginProblem(LoginType.JWXT) == null) session.schoolCourses(interactive = false) else null },
                isCurrent = current,
                unavailable = { campus.loginProblem(LoginType.JWXT) ?: ToolReply.failed("search_school_courses", "unavailable") },
            )
        },
        attendance = { limit ->
            site(LoginType.ATTENDANCE) { AttendanceAgentQuery.query(campus.attendance, cache, limit, current) }
        },
        fitness = { year ->
            siteText(LoginType.FITNESS) { fitnessAgentQuery(session.fitnessScores(interactive = false), year, current) }
        },
        coupons = { status ->
            siteText(LoginType.COUPON) { CouponAgentQuery.read(status, cache, campus.coupons::queryCoupons, current) }
        },
        library = { args -> site(LoginType.LIBRARY) { library(campus, args) } },
        card = { days, detail ->
            site(LoginType.CAMPUS_CARD) { CardAgentQuery.query(campus.card, cache, days, detail, current) }
        },
        materials = { args -> materials.query(args, canSave = true) },
        faculty = { args -> FacultyAgentQuery.query(args) { query, limit -> iosFacultySearch(query, limit) } },
        lms = { name, args -> site(LoginType.LMS) { lms.query(name, args) } },
        appGuide = { APP_GUIDE },
        advisor = { advisorContactText(session.cachedProfile()) },
        settings = { args -> settings.query(args) },
        activity = { args ->
            siteText(LoginType.SS) {
                campus.readActivities(args.argStr("action").orEmpty(), args.argStr("keyword"), args.argStr("id"), args.argStr("order"))
            }
        },
    )
}

/** 只看账号当前所在校区：查别的校区得先切过去，那是会留在学校系统里的改动。 */
private suspend fun library(campus: IosAgentCampus, args: JsonObject): ScheduleAgentResult {
    val reader = campus.libraryReader()
    return LibraryAgentQuery(
        floorAreas = { reader.getFloorAreas(it) },
        areaStats = { reader.cachedAreaStats },
        fallbackAreas = LibraryService.AREA_MAP,
        seats = { reader.getSeats(it) },
        plan = { campus.libraryPlan(reader, it) },
    ).readOnly(args, reader.getCurrentCampus(interactive = false), reader.fetchMyBooking())
}

private suspend fun rooms(
    source: EmptyRoomSource,
    args: JsonObject,
    accountId: String,
    preferred: String?,
    profile: String?,
): ScheduleAgentResult {
    val seat = { StudySeatStore.current(accountId)?.let { "my_seat: ${it.room}（${roomStayText(it.stay)}）" }.orEmpty() }
    val request = agentRoomRequest(args)
    if (request.room != null) return oneRoom(source, request.room!!, args.argStr("campus"), request.until, seat())
    return RoomAgentQueries.query(source, args, preferred, profile, mySeatLine = seat).let { ScheduleAgentResult(it.text, it.widget) }
}

/** 只问一间今天能坐到几点，正在上课的也照实说。「主楼A403」「主楼A-403教室」都认。 */
private suspend fun oneRoom(
    source: EmptyRoomSource,
    name: String,
    campus: String?,
    until: Int?,
    seatLine: String,
): ScheduleAgentResult {
    fun key(text: String) = text.filterNot { it == '-' || it == '－' || it.isWhitespace() }.removeSuffix("教室").lowercase() // l10n-ignore
    fun reply(text: String) = ScheduleAgentResult(if (seatLine.isEmpty()) text else "$seatLine\n$text")
    val wanted = key(name)
    val given = campus?.trim()?.removeSuffix("校区")?.takeIf { it.isNotEmpty() } // l10n-ignore
    // 创新港的楼在课表里写作「1-2050」，楼栋表里是「1号巨构」
    val building = CampusMaps.buildingOf(name).let { if (it.isNotEmpty() && it.all(Char::isDigit)) "${it}号巨构" else it } // l10n-ignore
    val places = CAMPUS_BUILDINGS.filterKeys { given == null || it.startsWith(given) }
        .flatMap { (area, buildings) -> buildings.map { area to it } }
    val (area, found) = places.firstOrNull { it.second == building }
        ?: places.filter { wanted.startsWith(key(it.second)) }.maxByOrNull { it.second.length }
        ?: return reply(ToolReply.notFound("building", building))
    val now = nowOnCampus()
    val rows = source.rooms(area, setOf(found), now.date.toString(), false, false) { _, _ -> }
    val room = rows.firstOrNull { key(it.name) == wanted }
        ?: return reply(ToolReply.notFound("room", name, rows.take(20).map { it.name }))
    val stay = RoomStay.of(room.status, now)
    val free = room.status.mapIndexedNotNull { index, status -> if (status == 0) index + 1 else null }
    val asked = until?.let {
        val enough = stay == RoomStay.RestOfDay || (stay as? RoomStay.Until)?.let { next -> next.minute >= it } == true
        "｜${if (enough) "能" else "不能"}一直坐到 ${minuteOfDayText(it)}" // l10n-ignore
    }.orEmpty()
    val text = "${room.name}｜${room.size} 座｜今天空闲节次 ${free.joinToString(",").ifEmpty { "无" }}｜${roomStayText(stay)}$asked" // l10n-ignore
    return reply(text).copy(
        widget = RoomWidget("${room.name} ${now.date}", listOf(room), -1, display = WidgetDisplay(view = "slots")),
    )
}

/** 演示账号能用的查询，全部读内置的演示数据，不联网。 */
internal val DEMO_AGENT_TOOLS = setOf(
    "get_calendar", "get_schedule", "get_exam_schedule", "search_school_courses", "get_empty_rooms", "get_attendance",
    "get_grades", "get_card_info", "get_library", "get_textbooks", "get_lms", "get_lms_activity",
    "preference", "open_page", "calculate", "app_guide", "search_campus_guide",
)

internal fun demoAgentQueries(demo: DemoScheduleHost, memory: AgentMemory): AcademicQueries {
    val account = demo.login.accountId
    val cache = demo.cache(account)
    val source = checkNotNull(demo.session.source)
    val calendar = CalendarAgentQueries(cache, demo.schoolCalendar, demoWeeks = demo.schoolCalendar.currentTerm.totalWeeks)
    val schedule = ScheduleAgentQueries(
        cache = cache,
        custom = { term -> demo.customCourses.getByTerm(account, term) },
        readHolidays = { demo.holidays.peekCached(cache) },
        nextTermNote = calendar::nextTermNote,
        loadMissing = { term ->
            if (term == null || term !in source.termList()) ToolReply.notFound("term", term.orEmpty())
            else {
                ScheduleCache.writeRawCourses(cache, term, source.schedule(term).courses)
                ScheduleCache.writeStartDate(cache, term, source.termStartDate(term), source.termWeeksOf(term) ?: 0)
                null
            }
        },
    )
    val lms = LmsAgentQueries(demo.lms, cache, storedDues = { emptyList() })
    val library = demo.library
    return AcademicQueries(
        schedule = { name, args -> schedule.query(name, args, examSource = source, isCurrent = { true }) },
        grades = { term -> agentGrades(demo.student.gradeReport(), term) },
        calendar = { args -> calendar.query(args) },
        textbooks = { course, term ->
            ScheduleAgentResult(TextbookAgentQuery.load(course, term, cache, account, source = { source }, isCurrent = { true }))
        },
        rooms = { args -> rooms(demo.emptyRooms, args, account, memory.preferredCampus(), demo.student.campus) },
        schoolCourses = { args -> SchoolCourseAgentQuery.search(args, open = { demo.student.schoolCourses }, isCurrent = { true }) },
        attendance = { limit -> AttendanceAgentQuery.query(demo.student.attendance, cache, limit) },
        library = { args ->
            LibraryAgentQuery(
                floorAreas = { floor -> library.areas(floor) },
                areaStats = { library.areaStats() },
                fallbackAreas = emptyMap(),
                seats = { library.seats(it) },
            ).readOnly(args, library.campus(), library.myBooking())
        },
        card = { days, detail -> CardAgentQuery.query(demo.student.campusCard, cache, days, detail) },
        lms = lms::query,
        appGuide = { APP_GUIDE },
    )
}
