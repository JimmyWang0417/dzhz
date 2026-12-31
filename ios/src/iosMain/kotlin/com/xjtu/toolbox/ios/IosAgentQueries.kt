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
import com.xjtu.toolbox.agent.GradesAgentQuery
import com.xjtu.toolbox.agent.LibraryAgentQuery
import com.xjtu.toolbox.agent.LmsAgentQueries
import com.xjtu.toolbox.agent.RoomAgentQueries
import com.xjtu.toolbox.agent.ScheduleAgentQueries
import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.agent.SchoolCourseAgentQuery
import com.xjtu.toolbox.agent.TextbookAgentQuery
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.advisorContactText
import com.xjtu.toolbox.agent.agentSeatLine
import com.xjtu.toolbox.agent.argStr
import com.xjtu.toolbox.agent.cachedScheduleLmsLinks
import com.xjtu.toolbox.agent.fitnessAgentQuery
import com.xjtu.toolbox.agent.preferredCampus
import com.xjtu.toolbox.agent.systemCalendarNote
import com.xjtu.toolbox.agent.yellowPageAgentQuery
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campus.IosAgentCampus
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.IosPublicHttp
import com.xjtu.toolbox.campus.fitnessScores
import com.xjtu.toolbox.campus.iosFacultySearch
import com.xjtu.toolbox.campus.iosLatestNotices
import com.xjtu.toolbox.campus.iosNotices
import com.xjtu.toolbox.campus.iosSchoolCalendar
import com.xjtu.toolbox.campus.iosYellowPages
import com.xjtu.toolbox.campus.schoolCourses
import com.xjtu.toolbox.campus.timetable
import com.xjtu.toolbox.emptyroom.text
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.zyxf.ZyxfAgentQuery
import com.xjtu.toolbox.zyxf.ZyxfTransfer
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject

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
        ensureIosSchedule(workspace, session, timetable = timetable, term = term)
        return null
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
            campus.loginProblem(LoginType.JWXT)?.let { AgentGradesResult(it) }
                ?: GradesAgentQuery.query(term, cache, current) { campus.reportedGrades() }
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
        rooms = { args ->
            RoomAgentQueries.query(
                campus.rooms, args, memory.preferredCampus(), session.cachedProfile()?.campusName,
                mySeatLine = { agentSeatLine(session.accountId) },
            ).let { ScheduleAgentResult(it.text, it.widget) }
        },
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
