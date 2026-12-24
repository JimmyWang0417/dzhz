package com.xjtu.toolbox.lms

import com.xjtu.toolbox.ui.components.drillTransform
import com.xjtu.toolbox.ui.input.platformInputProfile
import com.xjtu.toolbox.ui.components.pageBackgroundColor
import com.xjtu.toolbox.html.renderer.HtmlImageLoader

import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.media.VideoPlayerHost
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.formatTwoDigits
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.glass.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.daysUntil
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class HomeworkState { LOADING, FALLBACK, READY, PARTIAL }

private suspend inline fun <T> tryHomework(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/**
 * 页面数据缓存。
 *
 * [LmsScreen] 在课程列表 / 活动列表 / 活动详情之间切换时始终保持组合，数据和筛选放这里，
 * 返回上一层不再请求、也不丢筛选。课程列表和活动列表另外落盘：下次进来先显示上次的，
 * 联网拿到再换上，不用对着转圈等登录和请求。
 *
 * 落盘走宿主缝 [LmsCacheStore]；`null` = 本端不缓存。
 */
internal class LmsPageCache(private val disk: LmsCacheStore?) {
    var courses by mutableStateOf<List<LmsCourseSummary>>(emptyList())
    var selectedSemester by mutableStateOf<String?>(null)
    val activities = mutableStateMapOf<Int, List<LmsActivity>>()
    val bulletins = mutableStateMapOf<Int, List<LmsBulletin>>()
    /** 课程 id → 分栏（对齐新站课程侧栏）。 */
    val outlines = mutableStateMapOf<Int, LmsCourseOutline>()
    /** 课程 id → 当前看的栏（[LmsCategoryKeys] 或「公告」）；null = 全部。 */
    val selectedCategories = mutableStateMapOf<Int, String?>()
    /** 「课程 id/栏目」→ 栏内选中的类型；放这里而不是页内 remember，看完详情返回还在原来的筛选上。 */
    val selectedTypes = mutableStateMapOf<String, String?>()
    val details = mutableStateMapOf<Int, LmsActivity>()
    /** 学校公告与学堂消息。 */
    val messages = LmsMessagesState()
    val forumTopics = mutableStateMapOf<Int, List<LmsForumTopic>>()
    /** 讨论区分区 id →（已拉到第几页, 共几页）。 */
    val forumPaging = mutableStateMapOf<Int, Pair<Int, Int>>()
    val topicReplies = mutableStateMapOf<Int, List<LmsForumReply>>()

    /** 本次进入后已联网刷新过，返回时不再请求。 */
    var coursesSynced by mutableStateOf(false)
        private set
    private val syncedActivities = mutableSetOf<Int>()
    private val syncedBulletins = mutableSetOf<Int>()

    fun activitiesSynced(courseId: Int) = courseId in syncedActivities
    fun bulletinsSynced(courseId: Int) = courseId in syncedBulletins

    /** 取数与落盘的 IO 都由实现方自己包（见 [LmsSource] / [LmsCacheStore]），这里只按顺序编排。 */
    suspend fun syncCourses(source: LmsSource) {
        if (courses.isEmpty()) disk?.readCourses()?.let { courses = it }
        courses = source.myCourses().also { writeSafe { disk?.writeCourses(it) } }
        coursesSynced = true
    }

    /** 活动与分栏一起取；盘上有上次的先画出来（老版本只存了活动，没有分栏时按类型归）。 */
    suspend fun syncActivities(source: LmsSource, courseId: Int) {
        if (activities[courseId] == null) {
            val saved = disk?.readOutline(courseId)
                ?: disk?.readActivities(courseId)?.let { LmsCourseOutline(it, lmsCategoriesByType(it)) }
            saved?.let { applyOutline(courseId, it, live = false) }
        }
        val outline = source.courseOutline(courseId)
        applyOutline(courseId, outline, live = true)
        writeSafe {
            disk?.writeOutline(courseId, outline)
            disk?.writeActivities(courseId, outline.activities)
        }
        syncedActivities += courseId
    }

    /** [live] = 这次联网拿到的；盘上的只收「已交」，旧的「没交」不该挡住 [syncSubmitted] 现查。 */
    private fun applyOutline(courseId: Int, outline: LmsCourseOutline, live: Boolean) {
        outlines[courseId] = outline
        activities[courseId] = outline.activities
        if (live) submittedById.putAll(outline.homeworkSubmitted)
        else outline.homeworkSubmitted.forEach { (id, done) -> if (done && submittedById[id] == null) submittedById[id] = true }
    }

    suspend fun syncBulletins(source: LmsSource, courseId: Int) {
        if (bulletins[courseId] == null) disk?.readBulletins(courseId)?.let { bulletins[courseId] = it }
        bulletins[courseId] = source.courseBulletins(courseId).also { writeSafe { disk?.writeBulletins(courseId, it) } }
        syncedBulletins += courseId
    }

    /** 作业 id → 交过没有。列表接口不给 `user_submit_count`，看作业时由 [syncSubmitted] 逐条查详情补上。 */
    private val submittedById = mutableStateMapOf<Int, Boolean>()

    /** 打开过详情的以详情为准（刚交完返回就能更新），否则用 [syncSubmitted] 查到的；null = 还不知道。 */
    fun submitted(activity: LmsActivity): Boolean? =
        details[activity.id]?.let { it.userSubmitCount > 0 } ?: submittedById[activity.id]

    /**
     * 查过的「交没交」结论是否已经从盘上捞过一遍。
     *
     * 捞过一次就够了：盘上那份只做首屏兜底，之后 [syncSubmitted] 查到什么就以什么为准。
     * 挪成字段而不是每次判空，是因为「一次都没查过」和「查过、盘上还没有」要分清——
     * 后者不必反复去读盘。
     */
    private var submittedRestored = false

    /**
     * 首屏先把上次落盘的「交没交」捞出来。
     *
     * 列表接口不返回提交态，只能一条作业一次请求现查；重进思源学堂的那一刻，用户看到的
     * 是**一片没有「已提交」的作业**，要等那串请求陆续回来才慢慢补齐，中间还会因为失败
     * 而漏掉几条。所以查到的结论留一份在盘上，下次进来先按上次的结论画。
     */
    suspend fun restoreSubmitted() {
        if (submittedRestored) return
        val saved = tryHomework { disk?.readSubmitted() }.orEmpty()
        submittedRestored = true
        if (saved.isNotEmpty()) {
            // 本次进来已经现查到的（比如详情页看过）优先，别被盘上的旧结论盖掉
            saved.forEach { (id, done) -> if (submittedById[id] == null) submittedById[id] = done }
        }
    }

    private val submissionGate = Semaphore(4)

    /** 课程页和待办回退共用并发上限。每个结果到达就更新，慢请求不挡住其他作业。 */
    suspend fun syncSubmitted(source: LmsSource, homework: List<LmsActivity>) {
        restoreSubmitted()
        var changed = false
        coroutineScope {
            homework.filter { submitted(it) == null }.forEach { a ->
                launch {
                    submissionGate.withPermit {
                        val count = tryHomework { source.userSubmitCount(a.id) } ?: return@withPermit
                        submittedById[a.id] = count > 0
                        if (count > 0) changed = true
                    }
                }
            }
        }
        // 只记已交，避免刚交完返回还显示没交。
        if (changed) writeSafe { disk?.writeSubmitted(submittedById.filterValues { it }) }
    }

    var homeworkState by mutableStateOf(HomeworkState.LOADING)
        private set
    private val homeworkByCourse = mutableStateMapOf<Int, List<LmsActivity>>()
    private val scannedCourses = mutableStateSetOf<Int>()

    /** 与课程列表并行取。空列表也是成功，只有本端没接或查询失败才逐课查。 */
    suspend fun loadHomework(source: LmsSource) {
        if (homeworkState != HomeworkState.LOADING) return
        tryHomework { disk?.readTodos() }?.let(::showTodos)
        val todos = tryHomework { source.todos() }
        if (todos == null) {
            homeworkState = HomeworkState.FALLBACK
            return
        }
        showTodos(todos)
        homeworkState = HomeworkState.READY
        writeSafe { disk?.writeTodos(todos) }
    }

    private fun showTodos(todos: List<LmsTodo>) {
        val now = kotlin.time.Clock.System.now()
        val pending = todos.asSequence()
            .filter { it.type == "homework" }
            .map { LmsActivity(id = it.id, courseId = it.courseId, type = LmsActivityType.HOMEWORK,
                title = it.title, endTime = it.endTime) }
            .filter { it.deadlineInstant()?.let { due -> due > now } != false }
            .distinctBy { it.courseId to it.id }
            .sortedBy { it.deadlineInstant()?.toEpochMilliseconds() ?: Long.MAX_VALUE }
            .groupBy { it.courseId }
        homeworkByCourse.clear()
        homeworkByCourse.putAll(pending)
    }

    /** 上一轮逐课扫描时课程列表是不是已经联网同步过（没同步过的那轮扫的可能是缓存或空表）。 */
    private var scannedWithSyncedCourses = false

    /**
     * 每门课独立发布，没查到的课保留上次的待办，不能据此宣称作业都交了。
     * 待办接口不可用时才走这里；课程还没同步就扫过的（缓存 / 出错时的空表），课程同步好之后再扫一遍。
     */
    suspend fun scanOpenHomework(source: LmsSource, current: List<LmsCourseSummary>, coursesSynced: Boolean) {
        val rescan = homeworkState == HomeworkState.PARTIAL && coursesSynced && !scannedWithSyncedCourses
        if (homeworkState != HomeworkState.FALLBACK && !rescan) return
        scannedWithSyncedCourses = coursesSynced
        if (current.isEmpty()) {
            // 课程同步过、本学期确实没课：没有作业可查。课程还没拿到（加载出错）：如实说没查全，等课程到了再扫
            homeworkState = if (coursesSynced) HomeworkState.READY else HomeworkState.PARTIAL
            return
        }
        restoreSubmitted()
        val gate = Semaphore(3)
        val now = kotlin.time.Clock.System.now()
        var incomplete = false
        coroutineScope {
            current.forEach { course ->
                launch {
                    val id = course.id
                    // 上次没查全的这门课再查一次
                    val loaded = tryHomework {
                        gate.withPermit {
                            if (!activitiesSynced(id) || outlines[id]?.homeworkComplete == false) syncActivities(source, id)
                        }
                    }
                    if (loaded == null) {
                        incomplete = true
                        return@launch
                    }
                    // 学校回的活动列表和作业栏都不对：活动是空的也不代表没有待交作业
                    if (outlines[id]?.homeworkComplete == false) incomplete = true
                    val open = activities[id].orEmpty().filter {
                        it.type == LmsActivityType.HOMEWORK && !it.isClosed && it.deadlineInstant()?.let { due -> due > now } != false
                    }.sortedBy { it.deadlineInstant()?.toEpochMilliseconds() ?: Long.MAX_VALUE }
                    homeworkByCourse[id] = open
                    scannedCourses += id
                    syncSubmitted(source, open)
                    if (open.any { submitted(it) == null }) incomplete = true
                }
            }
        }
        homeworkState = if (incomplete) HomeworkState.PARTIAL else HomeworkState.READY
    }

    fun pendingOf(courseId: Int): List<LmsActivity> = homeworkByCourse[courseId].orEmpty().filter {
        // 学校待办本身就是未交。回退到活动列表时，必须确实查到未交才展示。
        if (courseId in scannedCourses) submitted(it) == false else submitted(it) != true
    }

    /** 落盘失败只记日志，不影响这一次取数的结果。 */
    private inline fun writeSafe(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("LmsPageCache", "write lms cache failed", e)
        }
    }
}

// ════════════════════════════════════════
//  导航状态
// ════════════════════════════════════════

private sealed class LmsPage {
    data object CourseList : LmsPage()
    /** 学堂消息与公告。 */
    data object Messages : LmsPage()
    data class ActivityList(val course: LmsCourseSummary) : LmsPage()
    /** [returnPage]：从别处（学堂消息）打开时返回到那儿；null = 返回所在课程。 */
    data class ActivityDetail(val course: LmsCourseSummary, val activity: LmsActivity, val returnPage: LmsPage? = null) : LmsPage()
    data class BulletinDetail(val course: LmsCourseSummary, val bulletin: LmsBulletin, val returnPage: LmsPage? = null) : LmsPage()
    data class ForumTopicDetail(val course: LmsCourseSummary, val activity: LmsActivity, val topic: LmsForumTopic, val returnPage: LmsPage? = null) : LmsPage()
    /** 视频播放器页面（直播 HLS 或录播） */
    data class VideoPlayer(
        val request: VideoPlayRequest,
        val returnPage: LmsPage,
    ) : LmsPage()
}

/**
 * 思源整页离开组合（去内置浏览器交作业、打开下载的文件、转给小岱）再回来时要接着的状态。
 *
 * 页面层级里装着课程、活动对象，存不进 rememberSaveable；那里只存一个令牌，对象放进程内表。
 * 同一个返回栈条目令牌不变；退出思源再进是新条目、新令牌，照常从课程列表（或深链目标）开始。
 */
private class LmsRetained(val cacheStore: LmsCacheStore?, initialCourseId: Int?) {
    val cache = LmsPageCache(cacheStore)
    var currentPage by mutableStateOf<LmsPage>(LmsPage.CourseList)
    var entryPage by mutableStateOf<LmsPage?>(null)
    var pendingCourseId by mutableStateOf(initialCourseId)
    var handledMessage = false
    var handledMessageKey: String? = null
    var listPlaceholder by mutableStateOf(initialCourseId != null)
}

private val retainedLms = mutableMapOf<String, LmsRetained>()

@Composable
private fun rememberRetainedLms(cacheStore: LmsCacheStore?, initialCourseId: Int?): LmsRetained {
    val token = androidx.compose.runtime.saveable.rememberSaveable { kotlin.random.Random.nextLong().toString() }
    return remember(token, cacheStore) {
        // 换了账号（缓存实例变了）就不沿用；只留最近几份，旧条目早已出栈
        retainedLms[token]?.takeIf { it.cacheStore === cacheStore }
            ?: LmsRetained(cacheStore, initialCourseId).also {
                retainedLms.remove(token)
                retainedLms[token] = it
                while (retainedLms.size > 4) retainedLms.remove(retainedLms.keys.first())
            }
    }
}

/** 子页面 rememberSaveable 状态的键，与各页 ScrollMemory 的键同粒度。 */
private val LmsPage.stateKey: String get() = when (this) {
    LmsPage.CourseList -> "courses"
    LmsPage.Messages -> "messages"
    is LmsPage.ActivityList -> "activities_${course.id}"
    is LmsPage.ActivityDetail -> "detail_${activity.id}"
    is LmsPage.BulletinDetail -> "bulletin_${bulletin.id}"
    is LmsPage.ForumTopicDetail -> "topic_${topic.id}"
    is LmsPage.VideoPlayer -> "video"
}
// ════════════════════════════════════════
//  入口
// ════════════════════════════════════════

/** Keep the entire deep link for expiry recovery, including an activity within a course. */
@Composable
fun MobileLmsPage(
    route: AppRoute.Lms,
    source: LmsSource,
    onBack: () -> Unit,
    navigate: (AppRoute) -> Unit,
    cacheStore: LmsCacheStore?,
    files: com.xjtu.toolbox.media.DownloadedFilesHost,
    videoPlayer: VideoPlayerHost,
    onAskAgent: (com.xjtu.toolbox.agent.AgentForward) -> Unit,
    warmUpSso: (suspend () -> Unit)? = null,
    sessionCurrent: () -> Boolean,
    onInitialRouteResolved: () -> Unit = {},
) {
    val hint = remember { LmsFeatureHint() }
    val web = LmsWebSession(sessionCurrent, warmUpSso, navigate)
    CompositionLocalProvider(LocalLmsRoute provides route, LocalLmsWeb provides web) {
        LmsScreen(
            source = source, onBack = onBack,
            initialCourseId = route.courseId, initialActivityId = route.activityId,
            initialBulletinId = route.bulletinId, initialMessages = route.messages,
            cacheStore = cacheStore, files = files, videoPlayer = videoPlayer,
            showFirstUseHint = hint.shouldShow, onFirstUseHintRead = hint::acknowledge,
            onAskAgent = onAskAgent,
            onInitialRouteResolved = onInitialRouteResolved,
        )
    }
}

private class LmsWebSession(
    val current: () -> Boolean,
    val warmUp: (suspend () -> Unit)?,
    val navigate: (AppRoute) -> Unit,
)

private val LocalLmsWeb = androidx.compose.runtime.staticCompositionLocalOf<LmsWebSession?> { null }

// 外层路由仍可见时，用户也可能已从作业返回课程列表。预热只属于发起它的详情页。
@Composable
private fun homeworkOpener(
    source: LmsSource,
    currentPage: () -> Boolean,
    fallback: ((String) -> Unit)?,
): ((String) -> Unit)? {
    val web = LocalLmsWeb.current ?: return fallback
    val scope = rememberCoroutineScope()
    val visible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    var opening by remember(source) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    DisposableEffect(source, visible, visible.value, currentPage()) {
        onDispose { opening?.cancel() }
    }
    return { url ->
        val current = { currentPage() && visible.value && web.current() }
        if (opening?.isActive != true && current()) {
            if (web.warmUp == null) web.navigate(AppRoute.Browser(url))
            else opening = scope.launch { openLmsWeb(url, web.warmUp, web.navigate, current) }
        }
    }
}

internal suspend fun openLmsWeb(
    url: String,
    warmUp: suspend () -> Unit,
    navigate: (AppRoute) -> Unit,
    current: () -> Boolean = { true },
) {
    if (!current()) return
    try {
        warmUp()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // The official page can still ask for sign-in. Do not log session details.
        Log.w("Lms", "web SSO warm-up failed")
    }
    kotlinx.coroutines.currentCoroutineContext().ensureActive()
    if (current()) navigate(AppRoute.Browser(url))
}

@Composable
fun LmsScreen(
    /** 本端的取数与落盘（Android / 桌面 = `:data` 的 `AppLmsSource`）。 */
    source: LmsSource,
    onBack: () -> Unit,
    /**
     * 从日程页点「思源学堂」进来时带的课程 ID：课程列表一到就直接翻到那门课的活动页。
     * 匹配不到（这门课没在思源开、或学期对不上）就停在课程列表，不额外报错——
     * 用户到了他要去的系统，只是少了一跳。
     */
    initialCourseId: Int? = null,
    initialActivityId: Int? = null,
    /** 课程列表 / 活动列表的落盘缓存：[LmsCacheStore] 已在按账号分命名空间那一层建好（`:app` 的 `AppLmsCache` 用 `remember(accountId)` 包；桌面传 null = 不缓存，取数照常）。 */
    cacheStore: LmsCacheStore? = null,
    /** 「功能说明」弹过了没。`:app` 与原实现同一个 pref 文件、同一个键（`feature_hints` / `lms_hint_shown`）。 */
    showFirstUseHint: Boolean = false,
    onFirstUseHintRead: () -> Unit = {},
    /** 把活动转给小岱（列表长按、详情页顶栏）。没接小岱的端传 null，两个入口都不出现。 */
    onAskAgent: ((com.xjtu.toolbox.agent.AgentForward) -> Unit)? = null,
    /**
     * 作业详情页「去提交作业」用的浏览器槽位（[ActivityDetailPage] 的同一个参数）。
     *
     * 作业提交只走学堂官方的 h5 页面，本 App 不实现提交：这里只负责把那一页打开。
     * 没接浏览器那一层的端传 null，按钮不出现（桌面端就是这样，它只把地址交给系统浏览器）。
     */
    onOpenUrl: ((String) -> Unit)? = null,
    /**
     * 已下载文件的登记表（与「我的-下载管理」同一份）。给了它，附件卡就能判断「这份资料是不是
     * 已经下过了」：下过且文件相同就不再重复下载，点一下直接打开（打开走下载管理那同一条路）。
     * `null` = 本端没有登记表 ⇒ 与以前一样：点了就下。
     */
    files: com.xjtu.toolbox.media.DownloadedFilesHost? = null,
    /** 视频播放槽位：`:app` 传 ExoPlayer 全屏页，桌面交给系统播放器；都不传时给一句说明页。 */
    videoPlayer: VideoPlayerHost? = null,
    initialBulletinId: Int? = null,
    initialMessages: Boolean = false,
    onInitialRouteResolved: () -> Unit = {},
) {
    val authExpiry = LocalAuthExpiry.current

    val fromMessage = source.supportsMessages && (initialMessages || initialBulletinId != null)
    val retained = rememberRetainedLms(cacheStore, initialCourseId.takeUnless { fromMessage })
    var currentPage by retained::currentPage
    val webSession = LocalLmsWeb.current
    val lmsScope = rememberCoroutineScope()
    // 子页面切走即销毁：列表位置由 ScrollMemory 恢复，顶栏折叠等 rememberSaveable 状态靠它一起恢复
    val pageStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    // 落盘缓存按账号分命名空间（`:app` 的实现是 `AppLmsCache`，切账号会换新实例），
    // 所以那份实例由调用方 remember 后传进来，这里只按它缓存数据。
    val cache = retained.cache
    /** 消息里点到的课：列表里有就用列表里那门，没有（往年课、全校公告）只带 id 和名字。 */
    fun courseOf(id: Int, name: String) = cache.courses.firstOrNull { it.id == id } ?: LmsCourseSummary(id = id, name = name)

    // 只跳一次：跳完把意图消费掉，否则用户从活动页返回课程列表会被立刻弹回去。
    var pendingCourseId by retained::pendingCourseId
    // 深链进来时「课程列表」这一页一直画占位，直到确定匹配不到那门课才露出列表。
    // 不能跟着 pendingCourseId 一起清：清掉它和切到活动页是同一帧，AnimatedContent 里淡出中的
    // 旧页会用新状态重组一次——占位变成完整课程列表，用户就看到「中间闪过思源学堂主页」。
    var listPlaceholder by retained::listPlaceholder
    // 报给小岱的是页内此刻那一层（课程列表 / 某课的活动 / 某个活动 / 公告 / 讨论帖），不是思源首页
    com.xjtu.toolbox.ui.components.ReportToPidai("思源学堂", hint = "要我帮你理一理快截止的作业吗？") { lmsSnapshot(currentPage, cache, listPlaceholder) }
    // 深链落地的那一页：从它返回直接退出思源，回到来处（日程、消息），不掉进用户没进过的上一层
    var entryPage by retained::entryPage
    LaunchedEffect(Unit) {
        // 占位期间 CourseListPage 没被组合，它那个"进页面就加载"的 effect 不会跑，
        // 得在这里把列表拉起来，否则一直转圈。不以 pendingCourseId 为键：落盘的列表一到就可能
        // 匹配上并清掉它，那样会把还在进行的联网刷新取消掉。
        if (pendingCourseId != null && !cache.coursesSynced) {
            runCatching {
                cache.syncCourses(source)
            }.onSuccess {
                if (cache.courses.isEmpty()) { pendingCourseId = null; listPlaceholder = false }
            }.onFailure {
                // 列表都拉不下来就别一直转圈：落回课程列表，由它显示错误和重试
                pendingCourseId = null
                listPlaceholder = false
            }
        }
    }
    LaunchedEffect(cache.courses, pendingCourseId, cache.coursesSynced) {
        val want = pendingCourseId ?: return@LaunchedEffect
        if (cache.courses.isEmpty()) return@LaunchedEffect
        val hit = cache.courses.firstOrNull { it.id == want }
        // 落盘的旧列表里没有（比如新学期刚加的课）：等联网结果再下结论
        if (hit == null && !cache.coursesSynced) return@LaunchedEffect
        // 匹配不到就老实落回课程列表，别把用户困在转圈里。
        if (hit == null) {
            listPlaceholder = false
        } else if (initialActivityId == null) {
            currentPage = LmsPage.ActivityList(hit)
        } else {
            val activity = try {
                if (!cache.activitiesSynced(hit.id)) cache.syncActivities(source, hit.id)
                cache.activities[hit.id]?.firstOrNull { it.id == initialActivityId }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) { null }
            currentPage = if (activity != null) LmsPage.ActivityDetail(hit, activity) else LmsPage.ActivityList(hit)
            if (activity == null) {
                com.xjtu.toolbox.platform.showBriefMessage("未能打开这项作业，请在课程中查找或刷新后重试")
            }
        }
        if (hit != null) entryPage = currentPage
        if (hit != null && (initialActivityId == null || currentPage is LmsPage.ActivityDetail)) {
            onInitialRouteResolved()
        }
        // 活动列表拉取完成才消费意图，避免改变 effect 的 key 取消自己。
        pendingCourseId = null
    }

    // 首次使用提示（`:app` 与原实现同一个 pref 文件、同一个键；桌面端也走 `keyValueStore` 的同一份）
    var showHint by remember(showFirstUseHint) { mutableStateOf(showFirstUseHint) }
    fun dismissHint() {
        showHint = false
        onFirstUseHintRead()
    }

    /** 课程与消息页共用公告入口：点开才标已读（新站同一时机），标成功才从本地未读里拿掉。 */
    fun openBulletin(b: LmsBulletin, course: LmsCourseSummary, returnPage: LmsPage? = null) {
        currentPage = LmsPage.BulletinDetail(course, b, returnPage)
        lmsScope.launch {
            if (runCatching { source.markBulletinRead(b) }.getOrDefault(false)) {
                cache.messages.unreadBulletins = cache.messages.unreadBulletins - if (b.courseId == 0) -b.id else b.id
            }
        }
    }

    suspend fun findBulletin(id: Int, courseId: Int): LmsBulletin? = try {
        source.bulletinDetail(id, courseId)?.takeIf { it.id == id && it.courseId == courseId }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    // 系统通知可能指向已翻出首屏的公告。只消费一次，避免回到前台时重复打开。
    LaunchedEffect(retained, source, fromMessage, initialBulletinId, initialCourseId, initialMessages) {
        val messageKey = "${initialMessages}_${initialBulletinId}_${initialCourseId}"
        if (!fromMessage || (retained.handledMessage && retained.handledMessageKey == messageKey)) return@LaunchedEffect
        val id = initialBulletinId.takeUnless { initialMessages }
        val courseId = initialCourseId ?: 0
        if (id != null) listPlaceholder = true
        val detail = if (id != null && id > 0 && courseId >= 0) findBulletin(id, courseId) else null
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (webSession?.current?.invoke() == false) return@LaunchedEffect
        if (detail != null) {
            openBulletin(detail, courseOf(courseId, if (courseId == 0) "全校公告" else "课程公告"))
            onInitialRouteResolved()
        } else {
            if (id != null) {
                cache.messages.tab = MessagesTab.Bulletins
                com.xjtu.toolbox.platform.showBriefMessage("未能打开这条公告，请在公告列表中查找")
            } else if (initialMessages) {
                cache.messages.tab = MessagesTab.Notifications
            }
            currentPage = LmsPage.Messages
        }
        entryPage = currentPage
        listPlaceholder = false
        retained.handledMessage = true
        retained.handledMessageKey = messageKey
    }

    /** 系统返回与各页顶栏返回同一个去处：带了 returnPage 的回到来处。 */
    fun goBack() {
        val cur = currentPage
        if (cur == entryPage) {
            onBack()
            return
        }
        currentPage = when (cur) {
            is LmsPage.VideoPlayer -> cur.returnPage
            is LmsPage.ForumTopicDetail -> cur.returnPage ?: LmsPage.ActivityDetail(cur.course, cur.activity)
            is LmsPage.ActivityDetail -> cur.returnPage ?: LmsPage.ActivityList(cur.course)
            is LmsPage.BulletinDetail -> cur.returnPage ?: LmsPage.ActivityList(cur.course)
            is LmsPage.ActivityList -> LmsPage.CourseList
            else -> LmsPage.CourseList
        }
    }
    BackHandler(enabled = currentPage !is LmsPage.CourseList) { goBack() }

    // 视频播放器独立渲染（全屏，不参与 AnimatedContent）
    // 视频播放器独立渲染（全屏，不参与 AnimatedContent）；没有播放器槽位时给一句如实说明
    val videoPage = currentPage as? LmsPage.VideoPlayer
    if (videoPage != null) {
        val request = videoPage.request
        val close = { currentPage = videoPage.returnPage }
        if (videoPlayer != null) {
            videoPlayer.Play(request, close)
        } else {
            LmsVideoUnavailable(request, close)
        }
        return
    }

    // 前后两页同时淡入淡出，中途都是半透明——没有底色时会透出导航栈底下的主页。
    // 外面包一层共享过渡：课程卡 ↔ 课程页、活动卡 ↔ 活动详情、消息 / 公告 ↔ 详情做一镜到底（见 LmsSharedTransition.kt）
    com.xjtu.toolbox.ui.components.SharedAnimatedContent(
        targetState = currentPage,
        modifier = Modifier.fillMaxSize().background(pageBackgroundColor),
        transitionSpec = {
            val forward = when {
                targetState is LmsPage.ActivityList && initialState is LmsPage.CourseList -> true
                targetState is LmsPage.Messages && initialState is LmsPage.CourseList -> true
                (targetState is LmsPage.ActivityDetail || targetState is LmsPage.BulletinDetail) && initialState is LmsPage.Messages -> true
                (targetState is LmsPage.ActivityDetail || targetState is LmsPage.BulletinDetail) && initialState is LmsPage.ActivityList -> true
                targetState is LmsPage.ForumTopicDetail && initialState is LmsPage.ActivityDetail -> true
                targetState is LmsPage.VideoPlayer -> true
                else -> false
            }
            // 一镜到底的几对页面只淡入淡出：飞的是那块共享的元素，整页再横滑就乱了。
            // 学堂消息 ↔ 活动 / 公告详情：消息行、公告行长成详情的信息卡；课程页的公告卡 ↔ 公告详情同理
            val sharedPair = (targetState is LmsPage.ActivityList && initialState is LmsPage.CourseList) ||
                (targetState is LmsPage.CourseList && initialState is LmsPage.ActivityList) ||
                (targetState is LmsPage.ActivityDetail && initialState is LmsPage.ActivityList) ||
                (targetState is LmsPage.ActivityList && initialState is LmsPage.ActivityDetail) ||
                (targetState is LmsPage.BulletinDetail && initialState is LmsPage.ActivityList) ||
                (targetState is LmsPage.ActivityList && initialState is LmsPage.BulletinDetail) ||
                ((targetState is LmsPage.ActivityDetail || targetState is LmsPage.BulletinDetail) && initialState is LmsPage.Messages) ||
                (targetState is LmsPage.Messages && (initialState is LmsPage.ActivityDetail || initialState is LmsPage.BulletinDetail))
            if (sharedPair) {
                com.xjtu.toolbox.ui.components.sharedFade()
            } else if (platformInputProfile.isPointer) {
                // 各页没有自己的底色，按透明页处理，免得推入时两页的字叠在一起
                drillTransform(fromDepth = if (forward) 0 else 1, toDepth = if (forward) 1 else 0, seeThrough = true)
            } else if (forward) {
                (slideInHorizontally { it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally { -it / 3 } + fadeOut())
            } else {
                (slideInHorizontally { -it / 3 } + fadeIn()) togetherWith
                    (slideOutHorizontally { it / 3 } + fadeOut())
            }
        },
        label = "LmsPage"
    ) { page ->
        // 思源搁在底栏上时，壳会给这个作用域打上「我是底栏页」的标记（LocalShellTabPage）。
        // 往里走的课程 / 活动 / 公告 / 讨论帖仍是二级页，不该在标题上左右滑切模块——
        // 所以非课程列表页把它摘掉，只有最外面那层列表继承标记。
        val ownedByShell = page is LmsPage.CourseList
        androidx.compose.runtime.CompositionLocalProvider(
            com.xjtu.toolbox.ui.components.LocalShellTabPage provides
                (ownedByShell && com.xjtu.toolbox.ui.components.LocalShellTabPage.current),
        ) {
        pageStates.SaveableStateProvider(page.stateKey) { when (page) {
            // 带着 courseId 进来时先显示占位：课程列表要等接口回来才能匹配到那门课，
            // 这中间把列表画出来，用户看到的就是"闪一下列表又跳走"。
            is LmsPage.CourseList -> if (listPlaceholder) {
                com.xjtu.toolbox.ui.components.LoadingState(message = null, modifier = Modifier.fillMaxSize())
            } else {
                CourseListPage(
                    source = source,
                    cache = cache,
                    onBack = onBack,
                    onCourseSelected = { currentPage = LmsPage.ActivityList(it) },
                    onOpenMessages = if (source.supportsMessages) { { currentPage = LmsPage.Messages } } else null,
                    showFirstUseHint = showHint,
                    onDismissFirstUseHint = ::dismissHint,
                )
            }
            is LmsPage.ActivityList -> ActivityListPage(
                source = source,
                cache = cache,
                course = page.course,
                // 标题栏返回箭头与系统返回键一致
                onBack = { goBack() },
                onActivitySelected = { currentPage = LmsPage.ActivityDetail(page.course, it) },
                onBulletinSelected = { openBulletin(it, page.course) },
                onOpenUrl = homeworkOpener(source, { currentPage === page }, onOpenUrl),
                onAskAgent = onAskAgent,
            )
            is LmsPage.ActivityDetail -> ActivityDetailPage(
                source = source,
                cache = cache,
                course = page.course,
                activity = page.activity,
                onBack = { goBack() },
                // 从别处直达这项作业时，给一个去课程页的入口；之后从课程页返回就回到课程列表
                onOpenCourse = if (page == entryPage) {
                    { entryPage = null; listPlaceholder = false; currentPage = LmsPage.ActivityList(page.course) }
                } else null,
                onTopicSelected = { topic -> currentPage = LmsPage.ForumTopicDetail(page.course, page.activity, topic, page) },
                onOpenActivity = { currentPage = LmsPage.ActivityDetail(page.course, it) },
                onAskAgent = onAskAgent,
                onOpenUrl = homeworkOpener(source, { currentPage === page }, onOpenUrl),
                sessionCurrent = { currentPage === page && (webSession?.current?.invoke() ?: true) },
                files = files,
                onPlayVideo = { request ->
                    currentPage = LmsPage.VideoPlayer(
                        request = request,
                        returnPage = page,
                    )
                }
            )
            is LmsPage.ForumTopicDetail -> LmsForumTopicDetailPage(
                source = source,
                cache = cache,
                course = page.course,
                activity = page.activity,
                topic = page.topic,
                files = files,
                onBack = { goBack() }
            )
            is LmsPage.BulletinDetail -> BulletinDetailPage(
                source = source,
                course = page.course,
                bulletin = page.bulletin,
                files = files,
                onBack = { goBack() }
            )
            LmsPage.Messages -> LmsMessagesPage(
                source = source,
                state = cache.messages,
                fromReminder = fromMessage,
                onBack = { goBack() },
                onOpenBulletin = { b ->
                    openBulletin(b, courseOf(b.courseId, if (b.courseId == 0) "全校公告" else ""), LmsPage.Messages)
                },
                onOpenNotification = { n ->
                    val course = courseOf(n.courseId, n.courseName)
                    val bulletinId = n.bulletinId
                    if (bulletinId != null) {
                        val cached = cache.messages.bulletins?.firstOrNull { it.id == bulletinId && it.courseId == n.courseId }
                        if (cached != null) {
                            openBulletin(cached, course, LmsPage.Messages)
                        } else {
                            lmsScope.launch {
                                val detail = findBulletin(bulletinId, n.courseId)
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                if (currentPage != LmsPage.Messages || cache.messages.openedNotification != n.id ||
                                    webSession?.current?.invoke() == false
                                ) return@launch
                                if (detail != null) openBulletin(detail, course, LmsPage.Messages)
                                else {
                                    cache.messages.tab = MessagesTab.Bulletins
                                    com.xjtu.toolbox.platform.showBriefMessage("未能打开这条公告，请在公告列表中查找")
                                }
                            }
                        }
                    } else currentPage = when {
                        n.courseId > 0 && n.activityId != null -> LmsPage.ActivityDetail(
                            course,
                            LmsActivity(id = n.activityId!!, courseId = n.courseId, type = n.activityType, title = n.title),
                            LmsPage.Messages,
                        )
                        n.courseId > 0 -> LmsPage.ActivityList(course)
                        else -> LmsPage.Messages
                    }
                },
                onInitialLoadResolved = { if (initialMessages) onInitialRouteResolved() },
            )
            is LmsPage.VideoPlayer -> { /* handled above */ }
        } }
        }
    }
}
// ════════════════════════════════════════
//  通用组件
// ════════════════════════════════════════

@Composable
internal fun BoxScope.LoadingIndicator(text: String) {
    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Spacer(Modifier.height(8.dp))
        Text(text, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
@Composable
internal fun BoxScope.ErrorRetry(message: String, onRetry: () -> Unit) {
    Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = MiuixTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onRetry, colors = ButtonDefaults.buttonColorsPrimary()) {
            Text("重试", color = MiuixTheme.colorScheme.onPrimary)
        }
    }
}
@Composable
internal fun BoxScope.EmptyState(icon: ImageVector, title: String, subtitle: String) {
    Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(48.dp), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Spacer(Modifier.height(12.dp))
        Text(title, fontSize = 15.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
/** 当前思源页的入口路由（带课程、活动深链参数）：会话过期重新登录后回到同一处，而不是课程列表。 */
val LocalLmsRoute = androidx.compose.runtime.staticCompositionLocalOf { AppRoute.Lms() }

/** 富文本配图的取图函数：走 [LmsSource.imageBytes]（学堂自己的图带登录态，外站图不带）。 */
@Composable
internal fun rememberLmsImageLoader(source: LmsSource): HtmlImageLoader =
    remember(source) { { url -> source.imageBytes(url) } }
@Composable
internal fun SectionHeader(title: String) {
    val ink = MiuixTheme.colorScheme.onSurface
    Text(
        title,
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        color = ink,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
    )
}
// ════════════════════════════════════════
//  工具函数
// ════════════════════════════════════════

/** 栏目名，照新站侧栏；学校新增的栏目原样显示 key。 */
internal fun lmsCategoryTitle(key: String): String = when (key) {
    LmsCategoryKeys.COURSEWARE -> "课件"
    LmsCategoryKeys.HOMEWORK -> "作业"
    LmsCategoryKeys.EXAM -> "测试"
    LmsCategoryKeys.FORUM -> "讨论区"
    LmsCategoryKeys.QUESTIONNAIRE -> "问卷"
    LmsCategoryKeys.LIVE -> "直播"
    LmsCategoryKeys.OTHER -> "其他"
    else -> key
}

internal fun LmsActivityType.displayName(): String = when (this) {
    LmsActivityType.HOMEWORK -> "作业"
    LmsActivityType.MATERIAL -> "资料"
    LmsActivityType.LESSON -> "课堂录播"
    LmsActivityType.LECTURE_LIVE -> "直播"
    LmsActivityType.PAGE -> "页面"
    LmsActivityType.FORUM -> "讨论区"
    LmsActivityType.QUESTIONNAIRE -> "问卷"
    LmsActivityType.ONLINE_VIDEO -> "在线视频"
    LmsActivityType.EXAM -> "测试"
    LmsActivityType.UNKNOWN -> "其他"
}
internal fun activityTypeVisual(type: LmsActivityType): Pair<ImageVector, Color> = when (type) {
    LmsActivityType.HOMEWORK -> Icons.AutoMirrored.Filled.Assignment to Color(0xFFE65100)
    LmsActivityType.MATERIAL -> Icons.Default.Description to Color(0xFF1565C0)
    LmsActivityType.LESSON -> Icons.Default.OndemandVideo to Color(0xFF512DA8)
    LmsActivityType.LECTURE_LIVE -> Icons.Default.LiveTv to Color(0xFFC62828)
    LmsActivityType.PAGE -> Icons.AutoMirrored.Filled.Article to Color(0xFF00796B)
    LmsActivityType.FORUM -> Icons.Default.Forum to Color(0xFF6D4C41)
    LmsActivityType.QUESTIONNAIRE -> Icons.Default.Quiz to Color(0xFFAD1457)
    LmsActivityType.ONLINE_VIDEO -> Icons.Default.PlayCircle to Color(0xFF00838F)
    LmsActivityType.EXAM -> Icons.Default.FactCheck to Color(0xFFD84315)
    LmsActivityType.UNKNOWN -> Icons.AutoMirrored.Filled.HelpOutline to Color(0xFF757575)
}
internal fun LmsSource.downloadToast(result: LmsDownloadResult, marked: Boolean = false): String = when (result) {
    LmsDownloadResult.Ok -> when {
        chooseDownloadLocation -> if (marked) "批改版已保存到所选位置" else "已保存到所选位置"
        marked -> "批改版已保存到下载管理"
        else -> "已保存到下载"
    }
    LmsDownloadResult.SavedWithoutRecord -> "文件已保存，但未能写入下载记录"
    LmsDownloadResult.Forbidden -> "活动已结束，学堂已关闭下载"
    LmsDownloadResult.Failed -> if (marked) "批改版下载失败" else "下载失败"
}

/** 没有播放器槽位时的说明页（桌面端）。 */
@Composable
private fun LmsVideoUnavailable(request: VideoPlayRequest, onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(request.title, color = MiuixTheme.colorScheme.onSurface, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            "当前版本暂不支持播放，请在思源学堂观看。",
            color = MiuixTheme.colorScheme.error,
            fontSize = 13.sp,
        )
        Button(onClick = onBack, colors = ButtonDefaults.buttonColorsPrimary()) {
            Text("返回", color = MiuixTheme.colorScheme.onPrimary)
        }
    }
}
internal fun fileTypeIcon(type: String): ImageVector = when {
    type.contains("pdf", true) -> Icons.Default.PictureAsPdf
    type.contains("image", true) || type.contains("png", true) || type.contains("jpg", true) -> Icons.Default.Image
    type.contains("video", true) -> Icons.Default.VideoFile
    type.contains("audio", true) -> Icons.Default.AudioFile
    type.contains("zip", true) || type.contains("rar", true) -> Icons.Default.FolderZip
    else -> Icons.AutoMirrored.Filled.InsertDriveFile
}
/**
 * 活动时间行（详情页信息卡）。
 *
 * 作业：`开始/可见 <begin> ~ 截止 <deadline>`
 * - 「可见」（`visible_start_at`）与「开始作答」（`start_time`）不是一回事，实测 65 份作业里
 *   32 份只有一个字段有值，所以缺哪个就用另一个顶上，别渲染成空的
 * - 「截止」取真 `deadline`（列表级字段，见 [com.xjtu.toolbox.lms.mergeBrief]）：`end_time` 是
 *   学堂关门时间，实测 4.6% 与 deadline 不同。下面 HomeworkMetaCard 也显示 deadline，
 *   两处取同一个值，才不会同屏出现两个不一样的「截止」
 *
 * 其余类型：只给 `start_time ~ end_time`，不加标签——课堂/直播的 endTime 是下课时间，
 * 叫「截止」是错的。
 */
fun lmsActivityTimeLine(activity: LmsActivity): String {
    val isHomework = activity.type == LmsActivityType.HOMEWORK
    val start = activity.startTime?.takeIf { it.isNotBlank() }
    val begin = start ?: activity.visibleStartAt?.takeIf { it.isNotBlank() }
    val beginLabel = if (!isHomework) "" else if (start == null) "可见 " else "开始 "
    val endLabel = if (isHomework) "截止 " else ""
    val end = if (isHomework) {
        activity.deadline?.takeIf { it.isNotBlank() } ?: activity.endTime?.takeIf { it.isNotBlank() }
    } else activity.endTime?.takeIf { it.isNotBlank() }
    return buildString {
        begin?.let { append(beginLabel).append(formatLmsTime(it)) }
        end?.let {
            if (isNotEmpty()) append(" ~ ")
            append(endLabel).append(formatLmsTime(it))
        }
    }
}
/** 将带偏移量的上游时间转换为学校时区；无偏移量的旧格式视为学校墙钟时间。 */
/** 截止的口语说法：今天 / 明天 / 周几（一周内）/ M/d，后跟 HH:mm。 */
internal fun dueLabel(due: kotlin.time.Instant): String {
    val at = com.xjtu.toolbox.util.campusDateTimeOf(due.toEpochMilliseconds())
    val days = com.xjtu.toolbox.util.todayOnCampus().daysUntil(at.date)
    val day = when (days) {
        0 -> "今天"
        1 -> "明天"
        in 2..6 -> com.xjtu.toolbox.util.weekdayZh(at.date.dayOfWeek.ordinal + 1)
        else -> "${at.month.ordinal + 1}/${at.day}"
    }
    return "$day ${formatTwoDigits(at.hour)}:${formatTwoDigits(at.minute)}"
}

fun formatLmsTime(raw: String): String {
    val text = raw.trim()
    val instant = lmsInstant(text)
    val campus = instant?.let { com.xjtu.toolbox.util.campusDateTimeOf(it.toEpochMilliseconds()) }
        ?: runCatching {
            kotlinx.datetime.LocalDateTime.parse(text.replace(' ', 'T'))
        }.getOrNull()
        ?: return text.take(16).replace('T', ' ')
    return "${campus.year}/${formatTwoDigits(campus.month.ordinal + 1)}/${formatTwoDigits(campus.day)} ${formatTwoDigits(campus.hour)}:${formatTwoDigits(campus.minute)}"
}

/** 思源此刻那一层给小岱看的内容。 */
private fun lmsSnapshot(page: LmsPage, cache: LmsPageCache, opening: Boolean): String = buildString {
    fun plain(html: String?, max: Int) = html.orEmpty().replace(Regex("<[^>]+>"), " ").replace(Regex("""\s+"""), " ").trim().take(max)
    fun courseLine(c: LmsCourseSummary) = "课程：${c.agentLabel()}"
    when (page) {
        LmsPage.CourseList -> {
            if (opening) {
                append("正在打开一门课（深链），还没落到课程页")
                return@buildString
            }
            // 与课程列表页同一个默认：没选过就是当前学期（有这学期的课时），空串是全部学期
            val current = currentLmsSemester(com.xjtu.toolbox.util.todayOnCampus())
            val shown = cache.selectedSemester ?: current.takeIf { label -> cache.courses.any { it.semesterLabel == label } }.orEmpty()
            val courses = if (shown.isEmpty()) cache.courses else cache.courses.filter { it.semesterLabel == shown }
            append("课程列表｜学期：${shown.ifEmpty { "全部" }}｜当前学期：$current｜共 ${courses.size} 门\n")
            courses.take(30).forEach { append("- ${it.agentLabel()}\n") }
        }
        LmsPage.Messages -> {
            append("学堂消息与公告\n")
            cache.messages.notifications?.take(15)?.forEach { append("- ${it.courseName} ${it.title}（${it.type}）\n") }
            cache.messages.bulletins?.take(15)?.forEach { append("- 公告：${it.title}\n") }
        }
        is LmsPage.ActivityList -> {
            append(courseLine(page.course)).append("｜活动列表")
            cache.selectedCategories[page.course.id]?.let { append("｜栏目：${lmsCategoryTitle(it)}") }
            append('\n')
            cache.activities[page.course.id].orEmpty().take(30).forEach { a ->
                append("- [${a.type.displayName()}] ${a.title}（id ${a.id}）")
                a.agentTimeText().takeIf { it.isNotEmpty() }?.let { append("｜$it") }
                cache.submitted(a)?.let { append(if (it) "｜已交" else "｜未交") }
                append('\n')
            }
            cache.bulletins[page.course.id].orEmpty().take(5).forEach { append("- [公告] ${it.title}｜${lmsAgentTime(it.createdAt).orEmpty()}\n") }
        }
        is LmsPage.ActivityDetail -> {
            val a = cache.details[page.activity.id] ?: page.activity
            append(courseLine(page.course)).append('\n')
            append("活动：[${a.type.displayName()}] ${a.title}（id ${a.id}）\n")
            a.agentTimeText().takeIf { it.isNotEmpty() }?.let { append("$it\n") }
            if (a.isClosed) append("已关闭\n")
            cache.submitted(a)?.let { append(if (it) "已提交\n" else "未提交\n") }
            if (a.uploads.isNotEmpty()) append("附件：${a.uploads.joinToString("、") { it.name }}\n")
            plain(a.description, 800).takeIf { it.isNotEmpty() }?.let { append("说明：$it\n") }
        }
        is LmsPage.BulletinDetail -> {
            append(courseLine(page.course)).append('\n')
            append("公告：${page.bulletin.title}｜${page.bulletin.createdBy.name}｜${lmsAgentTime(page.bulletin.createdAt).orEmpty()}\n")
            append(plain(page.bulletin.content, 800))
        }
        is LmsPage.ForumTopicDetail -> {
            append(courseLine(page.course)).append('\n')
            append("讨论帖：${page.topic.title}｜${page.topic.createdBy.name}｜${page.topic.replyCount} 条回复\n")
            append(plain(page.topic.content, 600)).append('\n')
            cache.topicReplies[page.topic.id].orEmpty().take(10).forEach { append("- 回复：${plain(it.content, 120)}\n") }
        }
        is LmsPage.VideoPlayer -> append("正在看视频：${page.request.title}${if (page.request.isLive) "（直播）" else ""}")
    }
}
