package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.JsSession
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.emptyroom.EmptyRoomStore
import com.xjtu.toolbox.emptyroom.LiveRoomApi
import com.xjtu.toolbox.emptyroom.queryRoomTimetable
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.HolidayApi
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleSourceRouter
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject

/**
 * 安卓、桌面和网页服务端共用的取数入口：站点会话怎么登、登不上怎么说，课表、考试、校历和空教室从哪来。
 * 查什么、怎么排版都在 `:feature:agent` 的公共查询里。
 */
class CampusQueries(
    private val manager: SessionManager?,
    private val cache: ScheduleCacheStore,
    private val customCourses: CustomCourseStore,
    calendar: SchoolCalendarSource,
    /** 对话中的查询允许宿主处理短信验证；自动卡片和后台任务保持静默。 */
    private val interactive: Boolean = false,
    private val current: () -> Boolean = { true },
) {
    /** 登好的站点；登不上时 [session] 为 null，[problem] 是给模型的原因。 */
    class Site(val session: SiteSession?, val problem: String = "")

    /** 每次只登一次；被拒、冷却由登录层记着，这里不重试。 */
    suspend fun site(type: LoginType): Site = try {
        manager?.let { Site(it.ensureSite(type, silent = !interactive, userInitiated = interactive)) }
            ?: Site(null, loginFailureReply(type, null))
    } catch (e: Exception) {
        if (e is CancellationException || e is AccountSwitchedFailure) throw e
        Site(null, loginFailureReply(type, e))
    }

    /** 登好 [type] 再查；登不上就回原因。 */
    suspend fun query(type: LoginType, read: suspend (SiteSession) -> ScheduleAgentResult): ScheduleAgentResult {
        val site = site(type)
        return site.session?.let { read(it) } ?: ScheduleAgentResult(site.problem)
    }

    private val calendarQueries = CalendarAgentQueries(cache, calendar)

    suspend fun calendar(args: JsonObject): String = calendarQueries.query(args)

    /** 缺哪学期的课表就在线补哪学期并写缓存，不让用户先去打开课表页；返回给模型的原因，null 表示已经就绪。 */
    suspend fun loadSchedule(term: String?): String? {
        val site = site(LoginType.JWXT)
        val session = site.session ?: return ToolReply.noCache(site.problem)
        ScheduleSourceRouter.ensureCached(cache, JwxtScheduleApi(session), manager, term, isCurrent = current)
        return null
    }

    /** 课表和考试。[lmsLinks]、[calendarNote] 没有的端不给。 */
    suspend fun schedule(
        name: String,
        args: JsonObject,
        lmsLinks: suspend () -> ScheduleAgentQueries.LmsLinks? = { null },
        calendarNote: suspend (LocalDate, Int, String, LocalDate) -> String = { _, _, _, _ -> "" },
    ): ScheduleAgentResult {
        val exams = if (name == "get_exam_schedule") site(LoginType.JWXT) else null
        return ScheduleAgentQueries(
            cache = cache,
            custom = { term -> customCourses.getByTerm(AccountContext.activeAccountId.orEmpty(), term) },
            readHolidays = { HolidayApi.getHolidayDates(cache) },
            changes = ScheduleSourceRouter::changeEvents,
            rememberCourseNames = true,
            lmsLinks = lmsLinks,
            systemCalendarNote = calendarNote,
            nextTermNote = calendarQueries::nextTermNote,
            loadMissing = ::loadSchedule,
        ).query(name, args, exams?.session?.let(::JwxtScheduleApi), examProblem = { exams?.problem }, isCurrent = current)
    }

    /** 空教室：某天的课表先走 CDN，拿不到直连教务（[sourcePref] 选了直查就直接直连）；此刻的状态要登智慧教室。 */
    fun rooms(
        store: EmptyRoomStore? = null,
        sourcePref: () -> String? = { null },
        here: suspend () -> Pair<Double, Double>? = { null },
        preferredCampus: () -> String? = { null },
        profileCampus: () -> String? = { null },
        seatAccount: () -> String? = { AccountContext.activeAccountId },
    ) = RoomAgentQueries(
        timetable = { campus, buildings, date, direct ->
            queryRoomTimetable(campus, buildings, date, store, preferDirect = direct) {
                site(LoginType.JWXT).session?.client ?: error("教务登录失败") // l10n-ignore
            }
        },
        liveSnapshot = { campus -> classrooms()?.let { LiveRoomApi(it, store).fetchCampus(campus) } },
        liveUnavailable = { "未登录" }, // l10n-ignore
        here = here,
        preferredCampus = preferredCampus,
        profileCampus = profileCampus,
        sourcePref = sourcePref,
        mySeatLine = { agentSeatLine(seatAccount()) },
    )

    /** 智慧教室不在 [LoginType] 里，按站点名登；没有保存账号时为 null，其余失败抛出，由空教室那边写明原因、改用课表。 */
    private suspend fun classrooms(): SiteSession? = try {
        manager?.ensureSite(JsSession.SITE_KEY, silent = !interactive, userInitiated = interactive)
    } catch (_: AuthExpiredException) {
        null
    }
}
