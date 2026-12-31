package com.xjtu.toolbox.agent

import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.schedule.ScheduleCache
import kotlinx.serialization.json.JsonObject

/** 偏好里记的校区（键名含「校区」的那条）。 */
fun AgentMemory.preferredCampus(): String? =
    all().firstOrNull { (key, _) -> "校区" in key }?.second?.takeIf { it.isNotBlank() }

/** 演示账号的空教室。 */
fun demoAgentRooms(demo: DemoScheduleHost, memory: AgentMemory): RoomAgentQueries = RoomAgentQueries.of(
    demo.emptyRooms, memory.preferredCampus(), demo.student.campus, mySeatLine = { agentSeatLine(demo.login.accountId) },
)

/** 演示账号的查询，全部读内置的演示数据，不登录。后面几项是公开站点，给了才有。 */
fun demoAgentQueries(
    demo: DemoScheduleHost,
    memory: AgentMemory,
    notices: (suspend (JsonObject) -> ScheduleAgentResult)? = null,
    yellowPage: (suspend (String?, String?, Int) -> String)? = null,
    faculty: (suspend (JsonObject) -> String)? = null,
    materials: (suspend (JsonObject) -> ScheduleAgentResult)? = null,
): AcademicQueries {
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
        schedule = { name, args -> schedule.query(name, args, examSource = source) },
        grades = { term -> agentGrades(demo.student.gradeReport(), term) },
        calendar = { args -> calendar.query(args) },
        textbooks = { course, term -> ScheduleAgentResult(TextbookAgentQuery.load(course, term, cache, account, source = { source })) },
        notices = notices,
        rooms = { args -> demoAgentRooms(demo, memory).answer(args).let { ScheduleAgentResult(it.text, it.widget) } },
        yellowPage = yellowPage,
        schoolCourses = { args -> SchoolCourseAgentQuery.search(args, open = { demo.student.schoolCourses }) },
        attendance = { limit -> AttendanceAgentQuery.query(demo.student.attendance, cache, limit) },
        library = { args ->
            val query = LibraryAgentQuery(
                floorAreas = { floor -> library.areas(floor) },
                areaStats = { library.areaStats() },
                fallbackAreas = emptyMap(),
                seats = { library.seats(it) },
            )
            val current = library.campus()
            // 演示数据各校区都有，不用先切校区
            val other = args.argStr("campus")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let(LibraryAgentQuery::matchCampus)?.takeIf { it != current }
            if (other != null) query.inCampus(other, args.argStr("area"), null)
            else query.readOnly(args, current, library.myBooking())
        },
        card = { days, detail -> CardAgentQuery.query(demo.student.campusCard, cache, days, detail) },
        materials = materials,
        faculty = faculty,
        lms = lms::query,
        appGuide = { APP_GUIDE },
    )
}
