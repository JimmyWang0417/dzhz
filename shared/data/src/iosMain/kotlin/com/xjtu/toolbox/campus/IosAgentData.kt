@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.campus

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.account.KtorScores
import com.xjtu.toolbox.account.coupons
import com.xjtu.toolbox.account.venues
import com.xjtu.toolbox.agent.ActivityConfirmWidget
import com.xjtu.toolbox.agent.AgentCallSink
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentGradesResult
import com.xjtu.toolbox.agent.AgentStreamResult
import com.xjtu.toolbox.agent.AgentTransport
import com.xjtu.toolbox.agent.KtorAgentWire
import com.xjtu.toolbox.agent.SecureAgentConfig
import com.xjtu.toolbox.agent.SsActivityAgentQuery
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.agentGrades
import com.xjtu.toolbox.agent.requestSpeechTranscript
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.attendanceSite
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.LoginCooldownException
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.PasswordInvalidatedException
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.libraryRequest
import com.xjtu.toolbox.auth.lmsAttachment
import com.xjtu.toolbox.auth.requestLms
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.card.CampusCardStore
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.coupon.CouponSource
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.emptyroom.sessionRooms
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.faculty.FacultyDirectSource
import com.xjtu.toolbox.faculty.FacultyKtor
import com.xjtu.toolbox.faculty.FacultyMember
import com.xjtu.toolbox.faculty.FacultySearchQuery
import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.library.LibraryPlanCache
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.library.SeatLayout
import com.xjtu.toolbox.lms.LMS_SITE_URL
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsActivityReader
import com.xjtu.toolbox.lms.LmsCourseCatalog
import com.xjtu.toolbox.lms.LmsDownloadJob
import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.lms.LmsIndexProfile
import com.xjtu.toolbox.lms.LmsOverview
import com.xjtu.toolbox.lms.LmsReplayVideo
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.lms.LmsUpload
import com.xjtu.toolbox.lms.lmsUploadContentUrl
import com.xjtu.toolbox.lms.parseLmsResponse
import com.xjtu.toolbox.notification.KtorNoticeSource
import com.xjtu.toolbox.notification.MergedNotificationPage
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.schedule.MobileScheduleRouter
import com.xjtu.toolbox.schedule.ScheduleChangeEvent
import com.xjtu.toolbox.ss.KtorSsActivitySite
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.safeIntOrNull
import com.xjtu.toolbox.venue.VenueSource
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.timeIntervalSince1970
import kotlin.random.Random

// 小岱要的模型连接、配置保险箱和校园取数。取数一律静默：撞上短信验证就如实报原因，不弹窗、不发短信。

/** 模型服务用的连接：不带学校 Cookie、不跟跳转、不重试。 */
internal val agentHttpClient: HttpClient by lazy {
    HttpClient(toolboxEngine()) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 60_000
            requestTimeoutMillis = 300_000
        }
    }
}

/** 流式对话与模型列表。[current] 返回 false（换了账号）时在途的请求作废。 */
class IosAgentModel(current: () -> Boolean) : AgentTransport {
    private val wire = KtorAgentWire(agentHttpClient, current)

    override val allowAutomaticContinuation: Boolean get() = wire.allowAutomaticContinuation

    override suspend fun stream(
        config: AgentConfig,
        reqBody: JsonObject,
        onDelta: suspend (String) -> Unit,
        onReasoningDelta: suspend (String) -> Unit,
    ): AgentStreamResult = wire.stream(config, reqBody, onDelta, onReasoningDelta)

    suspend fun models(config: AgentConfig): List<String> {
        check(config.apiKey.isNotBlank()) { SharedDataStrings.current.commonPleaseFillApiKey }
        return withContext(Dispatchers.IO) { wire.models(config) }
    }
}

/** 整段录音交给 DeepSeek 识别；本机识别用不了时才走它。 */
suspend fun iosSpeechTranscript(apiKey: String, wav: ByteArray): Result<String> =
    agentHttpClient.requestSpeechTranscript(apiKey, wav)

/** 小岱的配置连同密钥整份存在钥匙串里，按账号分；删账号时由账号层清掉。 */
class IosAgentVault(private val accountId: String) {
    private val vault = SecureAgentConfig()

    /** 没存过时是 null；钥匙串读不到或内容损坏时抛错。 */
    fun load(): AgentConfig? = vault.load(accountId)

    fun save(config: AgentConfig) = vault.save(accountId, config)
}

/** 最新通知，最多等 [deadlineMs]；到点没回来的来源记在结果的 skipped 里。 */
suspend fun iosLatestNotices(sources: List<NotificationSource>, deadlineMs: Long): MergedNotificationPage {
    val all = iosNotices
    return if (all is KtorNoticeSource) all.mergedWithin(sources, 1, deadlineMs) else all.merged(sources, 1)
}

/** 按姓名等条件连取几页教师，凑够 [limit] 位。 */
suspend fun iosFacultySearch(query: FacultySearchQuery, limit: Int): List<FacultyMember> {
    val transport = FacultyKtor(IosPublicHttp.client.engine)
    return try {
        FacultyDirectSource(transport).searchAll(query, limit)
    } finally {
        transport.close()
    }
}

private val planCache = LibraryPlanCache(cacheRoot = { iosCachesDirectory() }, modifiedMillis = ::modifiedMillis)

private fun modifiedMillis(path: String): Long {
    val modified = NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(NSFileModificationDate) as? NSDate
    return ((modified?.timeIntervalSince1970 ?: 0.0) * 1000).toLong()
}

/** 座位卡的平面图：只读缓存，没有就是 null。 */
suspend fun iosLibraryPlan(name: String): ByteArray? = withContext(Dispatchers.IO) { planCache.get(name) { null } }

/** 某个账号的校园数据，给小岱的工具用。跟着会话走，换账号后就作废。 */
class IosAgentCampus(private val session: IosCampusSession) {

    /**
     * 先静默登好 [type]；登得上返回 null，否则返回给模型看的原因。
     * 每次只登一次，被拒、冷却由登录层记着，这里不重试。
     */
    suspend fun loginProblem(type: LoginType): String? = try {
        if (!session.isSiteReady(type) && !session.canRefreshSilently()) {
            ToolReply.loginFailed(type.label, "auto_login_paused")
        } else {
            session.call { it.loginSite(type, interactive = false) }
            null
        }
    } catch (e: Exception) {
        when (e) {
            is CancellationException -> throw e
            is AccountSwitchedFailure -> throw StaleSessionOperation()
            is MfaRequiredException -> ToolReply.loginFailed(type.label, "sms_verification_required_in_app")
            is MfaCancelledException -> ToolReply.loginFailed(type.label, "sms_verification_cancelled")
            is CasGate.ThrottledException -> ToolReply.loginFailed(type.label, "cas_throttled", e.message)
            is PasswordInvalidatedException -> ToolReply.loginFailed(type.label, "cas_password_invalid; auto_login: off")
            is LoginCooldownException ->
                ToolReply.loginFailed(type.label, "cooldown; retry_after_s: ${e.retryAfterSeconds}")
            is AuthExpiredException -> ToolReply.notLoggedIn(type.label)
            else -> ToolReply.loginFailed(type.label, "connection", FriendlyError.of(e, SharedDataStrings.current.commonConnectFailedPrefix(type.label)))
        }
    }

    fun scheduleChanges(term: String): List<ScheduleChangeEvent> = MobileScheduleRouter.changeEvents(term, session.accountId)

    suspend fun grades(term: String?): AgentGradesResult {
        val reported = session.call {
            KtorScores(it, interactive = false, preciseInteractive = false).reportedGrades()
        }
        return agentGrades(reported, term)
    }

    /** 只读流水，不写考勤页那份本机记录。 */
    val attendance: AttendanceSource = AppAttendanceSource(attendanceSite(session.campus, interactive = false))

    val coupons: CouponSource = session.accounts.coupons(session.epoch, interactive = false)

    val card: CampusCardSource = session.accounts.campusCard(session.epoch, NoCardStore, interactive = false)

    /** 课表来自公开数据，实时状态要智慧教室登录。 */
    val rooms: EmptyRoomSource = session.campus.sessionRooms(session::isCurrent).source(iosPublicRooms, interactive = false)

    /**
     * 场馆的请求层在会话过期时只会交互式重登，所以调用前要先问 [loginProblem]。
     * 只用查询那几个方法，不下单。
     */
    val venues: VenueSource = session.accounts.venues(session.epoch, ::decodeCampusText)

    val lms: LmsSource = AgentLms(session)

    /** 图书馆只读：不切校区、不碰预约。 */
    fun libraryReader(): LibraryService = library.silentReader()

    private val library = LibraryService(exchange = { request -> session.call { it.libraryRequest(request) } })

    suspend fun libraryPlan(reader: LibraryService, area: String): Pair<String, SeatLayout>? {
        val layout = reader.getSeatLayout(area)
        val name = LibraryPages.planImageNames(area)[null] ?: return null
        return planCache.get(name, reader::getPlanImage)?.let { name to layout }
    }

    // ── 智慧社区活动 ──

    suspend fun readActivities(action: String, keyword: String?, id: String?, order: String?): String =
        withContext(Dispatchers.IO) { SsActivityAgentQuery(activityApi(interactive = false)).query(action, keyword, id, order) }

    /**
     * 报名 / 取消报名。没有 [confirmed] 时只核对条件、出确认卡，不提交；
     * [confirmed] 只有用户点卡片上的按钮才会带（调度循环会从模型的调用里剥掉它）。
     */
    suspend fun changeActivity(action: String, id: String?, confirmed: Boolean): String = withContext(Dispatchers.IO) {
        val key = id?.trim()?.takeIf { it.isNotEmpty() } ?: return@withContext ToolReply.missing("id")
        val api = activityApi(interactive = confirmed)
        val detail = api.detail(key)
        val refusal = when {
            action == "apply" -> detail.applyBlocker(nowOnCampus())
            !detail.applied -> SharedDataStrings.current.agentActivityNotApplied
            !detail.canCancel -> SharedDataStrings.current.agentActivityCancelForbidden
            else -> null
        }
        if (refusal != null) return@withContext ToolReply.failed(action, refusal)
        if (!confirmed) {
            val note = if (action == "apply" && detail.needReview) SharedDataStrings.current.agentActivityNeedsReview else ""
            currentCoroutineContext()[AgentCallSink]?.widgets?.add(
                ActivityConfirmWidget(
                    id = key, action = action, title = detail.base.title, start = detail.base.start, place = detail.place,
                    note = note, cardId = Random.nextLong().toULong().toString(36),
                ),
            )
            return@withContext ToolReply.CARD_SHOWN +
                "\ncard_display: activity_confirm; action=$action; user_taps_to_confirm; not_submitted_yet"
        }
        ensureCurrent()
        if (action == "apply") {
            api.apply(key) { ensureCurrent() }
            "ok: applied; ${detail.base.title}${if (detail.needReview) "; 需审核，结果看 mine" else ""}" // l10n-ignore
        } else {
            api.cancel(key)
            "ok: cancelled; ${detail.base.title}"
        }
    }

    private fun activityApi(interactive: Boolean) =
        SsActivityApi(KtorSsActivitySite(session.accounts, session.epoch, interactive))

    private fun ensureCurrent() {
        if (!session.isCurrent()) throw StaleSessionOperation()
    }
}

/** 小岱查余额不写校园卡页的快照：那份由页面自己管。 */
private object NoCardStore : CampusCardStore {
    override suspend fun load(accountId: String?): CampusCardSnapshot? = null
    override suspend fun persistCard(card: CardInfo, accountId: String?) = Unit
    override suspend fun persist(
        card: CardInfo,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) = Unit
}

/** 学堂的只读一面：课程、待办、活动详情，加上按需读附件。不标已读、不下载、不取回放地址。 */
private class AgentLms(private val session: IosCampusSession) : LmsSource {
    private suspend fun json(path: String, body: String? = null): JsonObject = withContext(Dispatchers.IO) {
        parseLmsResponse(
            session.call { it.requestLms("$LMS_SITE_URL/$path", body, interactive = false) },
            expired = { throw AuthExpiredException(LoginType.LMS.label) },
            invalid = { error(it) },
        )
    }

    private val overview = LmsOverview(get = { json(it) }, postJson = { path, body -> json(path, body) }, invalid = { error(it) })
    private val catalog = LmsCourseCatalog { json(it) }
    private val activities = LmsActivityReader(
        read = { json(it) },
        currentUser = { currentUserId() },
        replays = { _, _ -> emptyList() },
    )

    override suspend fun myCourses() = overview.courses()
    override suspend fun todos() = overview.todos()
    override suspend fun courseActivities(courseId: Int): List<LmsActivity> =
        catalog.activities(courseId) ?: error(SharedDataStrings.current.commonCourseActivityBadResponse)
    override suspend fun courseOutline(courseId: Int) = catalog.outline(courseId)
    override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) = activities.detail(activityId, brief)
    override suspend fun userSubmitCount(activityId: Int) = activities.submitCount(activityId)
    override suspend fun currentUserId(): Int? = json(LmsIndexProfile.PROFILE)["id"].safeIntOrNull()?.takeIf { it > 0 }
    override suspend fun htmlToPlainText(html: String): String = com.xjtu.toolbox.lms.htmlToPlainText(html)

    /** 读附件前刚查过活动详情，学堂是登着的；失败由调用方说明。 */
    override suspend fun uploadBytes(upload: LmsUpload): ByteArray? {
        val url = lmsUploadContentUrl(upload, allowPreview = true) ?: return null
        return withContext(Dispatchers.IO) {
            session.call { it.lmsAttachment(url, upload.name, upload.type, IosPublicHttp.client).bytes }
        }
    }

    override val supportsDownload = false
    override val supportsVideoQueue = false
    override suspend fun saveDownload(job: LmsDownloadJob): LmsDownloadResult = LmsDownloadResult.Failed
    override suspend fun queueReplayVideos(
        courseName: String,
        activityTitle: String,
        activityId: Int,
        videos: List<LmsReplayVideo>,
    ): Int = 0
    override fun publicPathLabel(): String = ""
}
