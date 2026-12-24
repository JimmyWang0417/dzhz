package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.emptyroom.EmptyRoomApi
import com.xjtu.toolbox.emptyroom.EmptyRoomDirectQuery
import com.xjtu.toolbox.emptyroom.EmptyRoomStore
import com.xjtu.toolbox.emptyroom.LiveRoomApi
import com.xjtu.toolbox.faculty.FacultyApi
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.toJavaTime
import com.xjtu.toolbox.yellowpage.YellowPageSource
import java.time.LocalDate

/**
 * 手机端与 serve 端共用的取数工具：时间与校历、课表、考试、空教室、黄页、教师检索。
 * 两端只差会话入口和数据源，由下面几个槽位接。
 */
abstract class CampusAgentTools(
    /** 记住的用户偏好（[AgentMemory]）。 */
    protected val memory: AgentMemory,
    /** 教师检索（公开站点）；测试可换成夹具。 */
    protected val faculty: FacultyApi,
    /** 演示账号的数据；非空时课表、校历、考试、空教室都从它取，不碰学校系统。 */
    protected val demo: DemoScheduleHost? = null,
) : AgentTools {
    protected abstract val sessionManager: SessionManager?

    /** 课表族 JSON 缓存。 */
    protected abstract val dataCache: ScheduleCacheStore
    protected abstract val customCourses: CustomCourseStore
    protected abstract val calendar: SchoolCalendarSource
    protected abstract fun yellowPage(): YellowPageSource

    /** 空教室的落盘缓存；null = 这一端不缓存。 */
    protected open val emptyRoomStore: EmptyRoomStore? get() = null

    /** 对话中的查询允许宿主处理短信验证；自动卡片和后台任务保持静默。 */
    protected open val allowInteractiveLogin: Boolean get() = false

    /** 空教室页的数据源偏好；没有这一屏的端走默认。 */
    protected open fun emptyRoomSourcePref(): String? = null

    /** 此刻位置（纬度、经度）；不能定位的端为 null。 */
    protected open suspend fun here(): Pair<Double, Double>? = null

    /** 学籍档案里的校区；没有时 null。 */
    protected open fun profileCampus(): String? = null

    /** 只读本机缓存（思源课程表、作业截止记录），不联网；这一端没有时为 null。 */
    protected open suspend fun lmsLinks(): ScheduleAgentQueries.LmsLinks? = null

    /** 偏好里记的校区（键名含「校区」的那条）。 */
    protected fun preferredCampus(): String? =
        memory.all().firstOrNull { (k, _) -> "校区" in k }?.second?.takeIf { it.isNotBlank() }

    /** 系统日历里 [from] 起 [days] 天的日程，一条一行；这一端读不到时空串。 */
    protected open suspend fun systemCalendarNote(from: LocalDate, days: Int, termCode: String, startDate: LocalDate): String = ""

    /** 本轮工具执行产出的富控件（课表卡 / 教室卡 / 考试卡…）；一轮结束时由调用方 drain。 */
    protected val pendingWidgets = mutableListOf<AgentWidget>()

    override fun drainWidgets(): List<AgentWidget> = pendingWidgets.toList().also { pendingWidgets.clear() }

    /** 记住的用户偏好，拼进系统提示。 */
    override fun memoryBlock(): String = memory.promptBlock()

    /**
     * 最近一次 [ensureSite] 失败的原因。给 [loginHint] 用。
     *
     * 不让 ensureSite 返回 sealed，是为了保住 `ensureSite(X) ?: return ...` 这个已经用了几十处的调用形状。
     * 只读查询可能同一轮并行跑（见 AgentRunner.prefetchParallel），所以原因记在这次调用自己的格子里
     * （[AgentCallSink.state]）；没有格子（一个接一个跑）时才用工具集共用的这一份。
     */
    private var sharedSiteError: Throwable? = null

    protected suspend fun lastSiteError(): Throwable? {
        val sink = kotlinx.coroutines.currentCoroutineContext()[AgentCallSink] ?: return sharedSiteError
        return sink.state[SITE_ERROR] as? Throwable
    }

    private companion object SiteErrorKey {
        const val SITE_ERROR = "site_error"
    }

    private suspend fun setSiteError(error: Throwable?) {
        val sink = kotlinx.coroutines.currentCoroutineContext()[AgentCallSink]
        if (sink != null) sink.state[SITE_ERROR] = error else sharedSiteError = error
    }

    /**
     * 取一个已登录的子系统会话。
     *
     * 对话中的查询允许宿主处理短信验证；自动卡片和后台任务保持静默。
     */
    protected suspend fun ensureSite(type: LoginType): SiteSession? = try {
        setSiteError(null)
        sessionManager?.ensureSite(type, silent = !allowInteractiveLogin, userInitiated = allowInteractiveLogin)
    } catch (e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        setSiteError(e)
        null
    }

    /** 同 [ensureSite]，给不在 [LoginType] 里的站点（智慧教室等）用。 */
    protected suspend fun ensureSiteKey(siteKey: String): SiteSession? = try {
        setSiteError(null)
        sessionManager?.ensureSite(siteKey, silent = !allowInteractiveLogin, userInitiated = allowInteractiveLogin)
    } catch (e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        setSiteError(e)
        null
    }

    /**
     * 登录失败的结果：只给系统名和原因，写成字段。怎么跟用户说、让用户做什么由模型自己判断。
     *
     * 原因要分开写：被熔断、撞 MFA、单纯断网时，一律说「去登录」会把用户支去做一件解决不了问题的事。
     */
    protected suspend fun loginHint(type: LoginType): String = loginFailureReply(type, lastSiteError())

    protected suspend fun findFaculty(args: kotlinx.serialization.json.JsonObject): String =
        FacultyAgentQuery.query(args, failure = { ToolReply.failed("find_faculty", it.message) }) { request, count ->
            faculty.searchAll(request, count)
        }

    private fun calendarQueries() = CalendarAgentQueries(
        dataCache, demo?.schoolCalendar ?: calendar, demo?.schoolCalendar?.currentTerm?.totalWeeks,
    )

    protected suspend fun getCalendar(args: kotlinx.serialization.json.JsonObject): String = calendarQueries().query(args)

    /**
     * 本学期，和日程页、首页、小组件认同一个键（[ScheduleCache.readCurrentTerm]）。
     * 以前取学期列表的第一个：教务把下学期挂出来以后它就排在最前，屁岱的日程写进了
     * 日程页压根不显示的学期。
     */
    protected fun cachedTermCode(): String? = ScheduleCache.readCurrentTerm(dataCache)

    protected fun cachedStartDate(term: String): LocalDate? = ScheduleCache.readStartDate(dataCache, term)?.toJavaTime()


    protected suspend fun searchYellowPage(query: String?, category: String?, limit: Int): String {
        return try {
            yellowPageAgentQuery(yellowPage(), query, category, limit)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ToolReply.failed("search_yellow_page", e.message)
        }
    }

    /**
     * 确保某学期（[targetTerm] 为空则当前学期）的课表 + 起始日就绪：缺失则在线拉取并写缓存。
     * 返回 null 表示就绪，否则为错误提示。
     */
    protected suspend fun ensureScheduleLoaded(targetTerm: String? = null): String? =
        scheduleQueries().ensureScheduleLoaded(targetTerm)

    private suspend fun loadMissingSchedule(term: String?): String? {
        if (demo != null) {
            val source = checkNotNull(demo.session.source)
            if (term == null || term !in source.termList()) return ToolReply.notFound("term", term.orEmpty())
            ScheduleCache.writeRawCourses(dataCache, term, source.schedule(term).courses)
            ScheduleCache.writeStartDate(dataCache, term, source.termStartDate(term), source.termWeeksOf(term) ?: 0)
            return null
        }
        val site = ensureSite(LoginType.JWXT)
            ?: return ToolReply.noCache(ToolReply.loginFailed("教务系统", "unreachable"))
        return try {
            com.xjtu.toolbox.schedule.ScheduleSourceRouter.ensureCached(
                dataCache, JwxtScheduleApi(site), sessionManager, term,
            )
            null
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException || e is com.xjtu.toolbox.error.AccountSwitchedFailure) throw e
            ToolReply.failed("get_schedule", e.message)
        }
    }

    private fun scheduleQueries() = ScheduleAgentQueries(
        cache = dataCache,
        custom = { term ->
            customCourses.getByTerm(demo?.login?.accountId ?: com.xjtu.toolbox.account.AccountContext.activeAccountId.orEmpty(), term)
        },
        readHolidays = {
            if (demo != null) demo.holidays.peekCached(dataCache)
            else com.xjtu.toolbox.schedule.HolidayApi.getHolidayDates(dataCache)
        },
        changes = { term -> if (demo == null) com.xjtu.toolbox.schedule.ScheduleSourceRouter.changeEvents(term) else emptyList() },
        rememberCourseNames = demo == null,
        lmsLinks = ::lmsLinks,
        systemCalendarNote = { from, days, term, start -> systemCalendarNote(from.toJavaTime(), days, term, start.toJavaTime()) },
        nextTermNote = { calendarQueries().nextTermNote(it) },
        loadMissing = ::loadMissingSchedule,
    )

    protected suspend fun getSchedule(dateStr: String?, term: String? = null): String {
        val result = scheduleQueries().schedule(dateStr, term)
        result.widget?.let { pendingWidgets.emitWidget(it) }
        return result.text
    }

    protected suspend fun getExamSchedule(): String {
        return try {
            val source = demo?.session?.source ?: JwxtScheduleApi(
                ensureSite(LoginType.JWXT) ?: return loginHint(LoginType.JWXT),
            )
            val result = scheduleQueries().loadExams(source)
            val widget = result.widget ?: return result.text
            pendingWidgets.emitWidget(widget)
            dataCache.writeJson("agent_exam", result.text)
            result.text
        } catch (e: com.xjtu.toolbox.auth.AuthExpiredException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is com.xjtu.toolbox.error.AccountSwitchedFailure) throw e
            agentStaleFallback(dataCache, "agent_exam", ToolReply.failed("get_exam_schedule", e.message))
        }
    }

    protected suspend fun getEmptyRooms(
        campus: String?, building: String?, section: Int?, date: String?, view: String = "auto",
        sections: List<Int> = emptyList(), minimum: Int = 1, from: String? = null,
    ): String {
        val result = RoomAgentQueries(
            timetable = { campusKey, buildings, day, direct ->
                demo?.let {
                    com.xjtu.toolbox.emptyroom.RoomTimetable(
                        it.emptyRooms.rooms(campusKey, buildings, day, false, false) { _, _ -> }, false,
                    )
                } ?: com.xjtu.toolbox.emptyroom.queryRoomTimetable(
                    campusKey, buildings, day, EmptyRoomApi(emptyRoomStore), preferDirect = direct,
                ) {
                    val directClient = ensureSite(LoginType.JWXT)?.client ?: error("教务登录失败")
                    EmptyRoomDirectQuery(directClient, emptyRoomStore)
                }
            },
            liveSnapshot = { campusKey ->
                demo?.emptyRooms?.liveSnapshot(campusKey, false)
                    ?: ensureSiteKey(com.xjtu.toolbox.auth.JsSession.SITE_KEY)?.let {
                        LiveRoomApi(it, emptyRoomStore).fetchCampus(campusKey)
                    }
            },
            liveUnavailable = { lastSiteError()?.javaClass?.simpleName ?: "未登录" },
            here = ::here, preferredCampus = ::preferredCampus, profileCampus = ::profileCampus,
            sourcePref = emptyRoomSourcePref(),
        ).runQuery(campus, building, section, date, view, sections, minimum, from)
        result.widget?.let { pendingWidgets.emitWidget(it) }
        return result.text
    }
}

internal inline fun String.ifNotEmpty(block: (String) -> String): String = if (isEmpty()) "" else block(this)

/** 站点登录失败的原因写成给模型看的状态行；[e] 为 null 是没登录。 */
fun loginFailureReply(type: LoginType, e: Throwable?): String = when (e) {
    is com.xjtu.toolbox.auth.MfaRequiredException ->
        ToolReply.loginFailed(type.label, "sms_verification_required_in_app")
    is com.xjtu.toolbox.auth.MfaCancelledException ->
        ToolReply.loginFailed(type.label, "sms_verification_cancelled")
    is com.xjtu.toolbox.auth.CasGate.ThrottledException ->
        ToolReply.loginFailed(type.label, "cas_throttled", e.message)
    is com.xjtu.toolbox.auth.PasswordInvalidatedException ->
        ToolReply.loginFailed(type.label, "cas_password_invalid; auto_login: off")
    is com.xjtu.toolbox.auth.LoginCooldownException ->
        ToolReply.loginFailed(type.label, "cooldown; retry_after_s: ${e.retryAfterSeconds}")
    is com.xjtu.toolbox.auth.AuthExpiredException ->
        ToolReply.loginFailed(type.label, "no_saved_credentials")
    null -> ToolReply.notLoggedIn(type.label)
    else -> ToolReply.loginFailed(type.label, "connection", e.message?.take(60))
}
