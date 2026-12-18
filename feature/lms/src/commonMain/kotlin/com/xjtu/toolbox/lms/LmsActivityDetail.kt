package com.xjtu.toolbox.lms

import com.xjtu.toolbox.ui.components.sharedText
import com.xjtu.toolbox.ui.glass.PageScaffold

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import com.xjtu.toolbox.ui.glass.tabContentPadding
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.showBriefMessage
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import com.xjtu.toolbox.platform.decodeImageForWidth
import kotlin.math.roundToLong
import kotlin.time.Clock
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.ui.components.rememberRetainedLazyListState
import com.xjtu.toolbox.ui.adaptive.readableWidth
import androidx.compose.foundation.lazy.staggeredgrid.items
import com.xjtu.toolbox.ui.glass.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import com.xjtu.toolbox.html.HtmlContent
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.media.DownloadedFilesHost
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior

private const val TAG = "LmsScreen"

// ════════════════════════════════════════
//  页面 3 — 活动详情
// ════════════════════════════════════════

@Composable
internal fun ActivityDetailPage(
    source: LmsSource,
    cache: LmsPageCache,
    course: LmsCourseSummary,
    activity: LmsActivity,
    onBack: () -> Unit,
    /** 从别处直达这项作业时去课程页的入口；null = 不显示。 */
    onOpenCourse: (() -> Unit)? = null,
    onTopicSelected: (LmsForumTopic) -> Unit = {},
    /** 打开同一门课里的另一项活动（直播没录播时去课件里的课堂录播）；null = 不给这个入口。 */
    onOpenActivity: ((LmsActivity) -> Unit)? = null,
    onAskAgent: ((com.xjtu.toolbox.agent.AgentForward) -> Unit)? = null,
    /**
     * 打开一个外部网页。作业的「提交」这一档只走学堂官方页面（h5），本 App 不自己实现提交
     * （选附件、正文、点提交都在官方页里）：[LmsActivityDetail] 只负责把地址拼出来交给它。
     * 没接浏览器那一层的端传 null，那个按钮就不出现。
     */
    onOpenUrl: ((String) -> Unit)? = null,
    /**
     * 已下载文件的登记表（与「我的-下载管理」同一份）。附件卡据此判断「这份资料是不是已经下过了」：
     * 下过且文件相同就**不再重复下载，点一下直接打开**（走的正是这一端下载管理里那同一条打开路径）。
     * `null` = 本端没有登记表（serve 形态）⇒ 与以前一样：点了就下。
     */
    files: DownloadedFilesHost? = null,
    onPlayVideo: (VideoPlayRequest) -> Unit
) {
    val authExpiry = LocalAuthExpiry.current
    val lmsRoute = LocalLmsRoute.current
    // 本端能不能把附件落下来（见 `LmsSource.supportsDownload` 的 KDoc）：serve 形态的附件只有
    // 元数据（serve 契约不投影三个地址）⇒ 附件卡只展示名字与大小，不画预览/下载那两个入口。
    val uploadSource = if (source.supportsImagePreview || source.supportsDownload) source else null
    val detail = cache.details[activity.id]
    var isLoading by remember { mutableStateOf(cache.details[activity.id] == null) }
    val listState = rememberRetainedLazyListState("lms_detail_${activity.id}")
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // 讨论区帖子列表
    val categoryId = (detail?.topicCategoryId ?: activity.topicCategoryId)
    val forumTopics = categoryId?.let { cache.forumTopics[it] }
    var isForumLoading by remember { mutableStateOf(false) }
    var forumErrorMsg by remember { mutableStateOf<String?>(null) }

    // 讨论区按页拉：接口每页约 10 帖，只拉第 1 页的话后面的帖子看不到（#1008）
    val forumPaging = categoryId?.let { cache.forumPaging[it] }
    fun loadForumTopics(more: Boolean = false) {
        if (categoryId == null || isForumLoading) return
        val next = if (more) (cache.forumPaging[categoryId]?.first ?: 0) + 1 else 1
        scope.launch {
            isForumLoading = true
            forumErrorMsg = null
            try {
                val res = source.forumCategoryTopics(categoryId, next)
                val before = if (more) cache.forumTopics[categoryId].orEmpty() else emptyList()
                cache.forumTopics[categoryId] = (before + res.topics).distinctBy { it.id }
                cache.forumPaging[categoryId] = next to res.pages
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "loadForumTopics error", e)
                forumErrorMsg = com.xjtu.toolbox.error.FriendlyError.of(e, "加载讨论区帖子失败")
            } finally {
                isForumLoading = false
            }
        }
    }

    LaunchedEffect(categoryId) {
        if (categoryId != null && cache.forumTopics[categoryId] == null) {
            loadForumTopics()
        }
    }

    var replayStates by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var replayStatesTick by remember { mutableStateOf(0) }

    // 思源学堂回放下载：走 media.DownloadManager 队列。
    // download_url 本身就是直链，不必再解析。
    // 直播流（HLS/m3u8）不提供下载——它不是单文件，按分片下载另属一套实现。
    fun enqueueDownload(replayActivityId: Int, video: LmsReplayVideo, title: String) {
        if (video.fileDownloadUrl == null) {
            showBriefMessage("该视频不支持下载")
            return
        }
        scope.launch {
            runCatching {
                source.queueReplayVideos(
                    courseName = course.name,
                    activityTitle = title,
                    activityId = replayActivityId,
                    videos = listOf(video),
                )
            }.onSuccess { n ->
                replayStatesTick++
                showBriefMessage(if (n > 0) "已加入下载队列" else "本端不支持排队下载")
            }.onFailure {
                Log.e(TAG, "enqueue lms download failed", it)
                showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(it, "加入下载"))
            }
        }
    }

    // quiet = 手上已有缓存，后台再拉一遍：去网页交完作业回来要看到新状态（#1008）。
    // 静默刷新失败不打断，页面继续显示缓存
    var detailJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun loadDetail(quiet: Boolean = false) {
        if (detailJob?.isActive == true) return
        detailJob = scope.launch {
            if (!quiet) isLoading = true
            errorMsg = null
            try {
                // 详情接口不返回 deadline，得把列表里那条一起传进去（见 LmsApi.mergeBrief）
                val loaded = source.activityDetail(activity.id, activity)
                cache.details[activity.id] = loaded
                scope.launch(kotlinx.coroutines.Dispatchers.Default) { recordSubmission(loaded, course.name) }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is com.xjtu.toolbox.error.SessionExpiredFailure) {
                    if (!quiet) authExpiry.onAuthExpired(lmsRoute, onBack)
                } else {
                    Log.e(TAG, "loadDetail error", e)
                    if (!quiet) errorMsg = com.xjtu.toolbox.error.FriendlyError.of(e, "加载课程详情")
                }
            } finally {
                isLoading = false
            }
        }
    }

    // 进页面：没缓存就正常加载，有缓存就后台刷新；从别的页面（如学堂网页）回到这里时也刷新一次
    val pageVisible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    LaunchedEffect(Unit) {
        var wasVisible = false
        androidx.compose.runtime.snapshotFlow { pageVisible.value }.collect { visible ->
            if (visible && !wasVisible) loadDetail(quiet = cache.details[activity.id] != null)
            wasVisible = visible
        }
    }

    // 已结束的直播自己的录播拿不到地址时，往同一时间找：学校重复排课时同一节课有两条直播、录像只挂在其中一条上；
    // 再没有就是课件里那条课堂录播（下课后另生成的活动，两边没有关联字段，只有开始时间相同）
    var siblingReplay by remember { mutableStateOf<LmsActivity?>(null) }
    var lessonReplay by remember { mutableStateOf<LmsActivity?>(null) }
    LaunchedEffect(detail?.id) {
        val d = detail ?: return@LaunchedEffect
        if (d.type != LmsActivityType.LECTURE_LIVE || d.liveStatus in LiveNotEnded) return@LaunchedEffect
        if (d.liveReplayVideos.any(LmsReplayPlayback::playable)) return@LaunchedEffect
        val start = d.startTime.toInstantOrNull() ?: return@LaunchedEffect
        val siblings = (cache.activities[course.id] ?: runCatching { source.courseActivities(course.id) }.getOrNull())
            .orEmpty().filter { it.id != d.id && it.startTime.toInstantOrNull() == start }
        for (live in siblings.filter { it.type == LmsActivityType.LECTURE_LIVE }) {
            val loaded = cache.details[live.id]
                ?: runCatching { source.activityDetail(live.id, live) }.getOrNull()?.also { cache.details[live.id] = it }
            if (loaded?.liveReplayVideos?.any(LmsReplayPlayback::playable) == true) {
                siblingReplay = loaded
                return@LaunchedEffect
            }
        }
        lessonReplay = siblings.firstOrNull { it.type == LmsActivityType.LESSON }
    }
    val hasOwnReplay = detail?.liveReplayVideos?.any(LmsReplayPlayback::playable) == true
    val replayActivityId = if (hasOwnReplay) activity.id else siblingReplay?.id ?: activity.id
    LaunchedEffect(source, replayActivityId, replayStatesTick) {
        if (!source.supportsVideoQueue) return@LaunchedEffect
        suspend fun loadStates() {
            try {
                replayStates = source.replayDownloadStates(replayActivityId)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                replayStates = emptyMap()
            }
        }
        val changes = source.replayQueueChanges
        if (changes != null) {
            val refreshes = Channel<Unit>(Channel.CONFLATED)
            launch(start = CoroutineStart.UNDISPATCHED) { changes.collect { refreshes.trySend(Unit) } }
            refreshes.trySend(Unit)
            for (event in refreshes) loadStates()
        } else {
            loadStates()
            while (replayStates.values.any { it == "pending" || it == "downloading" }) {
                kotlinx.coroutines.delay(1500)
                loadStates()
            }
        }
    }

    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt；
    // 播放器另开全屏页（本函数外的 VideoPlayer 分支），不在这里，不受影响。
    PageScaffold(
        // 顶栏只交代是哪门课：活动标题交给下面的信息卡，不在顶栏、卡片里各写一遍
        title = course.name,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 书本图标而不是四个字（#380）：顶栏右侧和小岱按钮并排，图标更整齐
                if (onOpenCourse != null) {
                    com.xjtu.toolbox.ui.glass.CouiToolbarActionButton(onClick = onOpenCourse) {
                        top.yukonga.miuix.kmp.basic.Icon(
                            Icons.AutoMirrored.Filled.MenuBook,
                            contentDescription = "打开课程",
                            tint = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface,
                        )
                    }
                }
                if (onAskAgent != null) {
                    com.xjtu.toolbox.ui.components.AskAgentAction(summary = "把这项${activity.type.displayName()}的标题和说明发给小岱") {
                        // 详情加载完就带上说明，没加载完也能发（小岱可以自己查）
                        onAskAgent(com.xjtu.toolbox.agent.AgentForward.lmsActivity(course, detail ?: activity, activity.type.displayName()))
                    }
                }
            }
        },
    ) { page ->
        Box(Modifier.fillMaxSize()) {
            when {
                // 详情没回来时先摆出列表里就有的那张信息卡：一镜到底的落点要在第一帧就在
                isLoading -> Column(
                    Modifier.fillMaxSize().readableWidth().padding(start = 16.dp, end = 16.dp, top = page.top + 12.dp),
                ) {
                    ActivityInfoCard(activity, course.name)
                    Box(Modifier.fillMaxWidth().weight(1f)) { LoadingIndicator("加载活动详情…") }
                }
                errorMsg != null -> ErrorRetry(errorMsg!!) { loadDetail() }
                detail != null -> {
                    val d = detail

                    // 视频源要求带同源请求头，否则 CDN 直接 403。
                    // 直播分支一直带着这两个头能正常播，回放分支之前传的是 emptyMap()，
                    // 于是 ExoPlayer 取流被拒（日志：Source error → Response code: 403）。
                    // 提到这里共用，避免两个分支再次走散。
                    val lmsVideoHeaders = mapOf(
                        "Origin" to source.siteUrl,
                        "Referer" to "${source.siteUrl}/",
                    )
                    val enqueueReplay: ((LmsReplayVideo, String) -> Unit)? =
                        if (source.supportsVideoQueue) { video, title -> enqueueDownload(replayActivityId, video, title) }
                        else null
                    val replayKey: (LmsReplayVideo) -> String? = { source.replayQueueKey(replayActivityId, it) }
                    com.xjtu.toolbox.ui.glass.ReportScrollPosition(listState, scrollBehavior)
                    LazyColumn(
                        state = listState,
                        // 活动详情是一篇从上往下读的内容，宽屏限宽居中，不拉满整个平板
                        modifier = Modifier.fillMaxSize().readableWidth(),
                        contentPadding = tabContentPadding(PaddingValues(start = 16.dp, end = 16.dp, top = page.top + 12.dp, bottom = 12.dp))
                    ) {
                        // 基本信息卡
                        item(key = "info") { ActivityInfoCard(d, course.name) }

                        // 正文（HTML 去标签后展示）
                        // 跨模块无法 smart cast（`public API property declared in different module`）：
                        // 先落成本地非空 val，判断与使用都走它。
                        val desc = d.description.orEmpty()
                        if (desc.isNotBlank()) {
                            item(key = "desc") {
                                // 正文（富文本 HTML 原生渲染；配图走 `LmsSource.imageBytes` 带登录态）
                                SectionHeader(if (d.type == LmsActivityType.HOMEWORK) "作业描述" else "内容")
                                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    HtmlContent(
                                        html = desc,
                                        imageLoader = rememberLmsImageLoader(source),
                                        baseUrl = source.siteUrl,
                                        modifier = Modifier.padding(16.dp)
                                    )
                                }
                            }
                        }

                        // 附件
                        if (d.uploads.isNotEmpty()) {
                            item(key = "uploads_header") { SectionHeader("附件 (${d.uploads.size})") }
                            items(d.uploads, key = { "upload_${it.id}" }) { upload ->
                                UploadCard(upload, uploadSource, activityClosed = d.isClosed, files = files)
                            }
                        }

                        // 作业信息 + 提交记录
                        if (d.type == LmsActivityType.HOMEWORK) {
                            item(key = "hw_meta") { HomeworkMetaCard(d) }

                            // 「去提交作业」：只把学堂官方的 h5 提交页打开，本 App 不实现提交本身
                            // （选附件、填正文、点提交都在官方页里）。活动已结束时不给这个入口 ——
                            // 学堂自己在那一侧也会拒，画一个点了只会报错的按钮没有任何意义。
                            val openUrl = onOpenUrl
                            if (source.supportsLocalSubmission && !d.isClosed && d.userSubmitCount == 0) {
                                item(key = "hw_submit") {
                                    var submitting by remember { mutableStateOf(false) }
                                    Button(enabled = !submitting, onClick = {
                                        submitting = true
                                        scope.launch {
                                            try {
                                                cache.details[activity.id] = source.submitLocally(activity.id)
                                                showBriefMessage("演示作业已提交")
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                showBriefMessage(e.message ?: "提交失败")
                                            } finally {
                                                submitting = false
                                            }
                                        }
                                    }) { Text("提交演示作业") }
                                }
                            } else if (openUrl != null && !d.isClosed) {
                                item(key = "hw_submit") {
                                    OpenOfficialPageButton(
                                        text = if (d.userSubmitCount > 0) "再交一次（学堂网页）" else "去提交作业",
                                        source = source,
                                        activity = d,
                                        onOpenUrl = openUrl,
                                    )
                                }
                            }

                            // 提交记录：那一块里有提交人的姓名与学号（红线）⇒ serve 形态拿不到
                            // （`submissionList` 恒 null）。此时**整块不画** —— 画「还没有提交记录」
                            // 会把「拿不到」说成「真没交」，那是两件事（见 `LmsSource.supportsSubmissionList`）。
                            if (source.supportsSubmissionList) {
                                val submissions = d.submissionList?.list.orEmpty()
                                if (d.submissionList == null) {
                                    // null = 这次没拉到（空列表才是真没交），不能说成「还没有提交记录」（#1008）
                                    item(key = "sub_failed") {
                                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                            ErrorRetry("提交记录没拉到") { loadDetail(quiet = true) }
                                        }
                                    }
                                } else if (submissions.isNotEmpty()) {
                                    item(key = "sub_header") { SectionHeader("提交记录 (${submissions.size})") }
                                    items(submissions, key = { "sub_${it.id}" }) { sub ->
                                        SubmissionCard(sub, uploadSource, activityClosed = d.isClosed, files = files)
                                    }
                                } else {
                                    // 一条都没有时必须明确说出来。之前这里什么都不渲染，
                                    // 用户分不清是「没交」还是「加载失败」。
                                    item(key = "sub_empty") { NoSubmissionCard(closed = d.isClosed) }
                                }
                            }
                        }

                        // 课堂回放 (LESSON 类型)
                        if (d.type == LmsActivityType.LESSON && d.replayVideos.isNotEmpty()) {
                            replayItems("replay", "课堂回放", d.title, d.replayVideos, lmsVideoHeaders, replayStates, replayKey, enqueueReplay, onPlayVideo)
                        }

                        // 直播/录播信息 (LECTURE_LIVE 类型)
                        if (d.type == LmsActivityType.LECTURE_LIVE) {

                            // HLS 直播流 — 用视频播放器播放
                            if (d.liveStreams.isNotEmpty()) {
                                item(key = "live_play_btn") {
                                    val instrStream = d.liveStreams.find { it.isInstructor }
                                    val encStream = d.liveStreams.find { it.isEncoder }
                                    Button(
                                        onClick = {
                                            onPlayVideo(VideoPlayRequest(
                                                title = d.title,
                                                instructorUrl = instrStream?.src,
                                                encoderUrl = encStream?.src ?: d.liveStreams.first().src,
                                                isLive = true,
                                                headers = lmsVideoHeaders,
                                                startInDual = true,
                                            ))
                                        },
                                        colors = ButtonDefaults.buttonColorsPrimary(),
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                                    ) {
                                        Icon(Icons.Default.LiveTv, null, Modifier.size(18.dp), tint = MiuixTheme.colorScheme.onPrimary)
                                        Spacer(Modifier.width(6.dp))
                                        Text("多机位观看直播", color = MiuixTheme.colorScheme.onPrimary)
                                    }
                                }
                                // 单独的流列表
                                // label 可能缺（解析时填空串）、几路同名：按地址认，同一地址只留一路
                                items(d.liveStreams.distinctBy { it.src }, key = { "stream_${it.src}" }) { stream ->
                                    LiveStreamCard(stream) {
                                        onPlayVideo(VideoPlayRequest(
                                            title = "${d.title} - ${stream.readableLabel}",
                                            instructorUrl = stream.src.takeIf { stream.isInstructor },
                                            encoderUrl = stream.src.takeUnless { stream.isInstructor },
                                            isLive = true,
                                            headers = lmsVideoHeaders,
                                        ))
                                    }
                                }
                            }

                            // 录播：只列有地址的；自己没有就用同一时间那条直播的，再没有就指向课件里的课堂录播
                            val replays = d.liveReplayVideos.filter(LmsReplayPlayback::playable)
                                .ifEmpty { siblingReplay?.liveReplayVideos?.filter(LmsReplayPlayback::playable).orEmpty() }
                            if (replays.isNotEmpty()) {
                                replayItems("live_replay", "课堂录播", d.title, replays, lmsVideoHeaders, replayStates, replayKey, enqueueReplay, onPlayVideo)
                            } else {
                                val lesson = lessonReplay
                                if (lesson != null && onOpenActivity != null) {
                                    item(key = "live_lesson_replay") { LessonReplayCard(lesson) { onOpenActivity(lesson) } }
                                }
                            }
                        }

                        // 讨论区帖子列表 (FORUM 类型)
                        if (d.type == LmsActivityType.FORUM) {
                            val topics = forumTopics
                            item(key = "forum_topics_header") {
                                SectionHeader(if (topics != null) "帖子列表 (${topics.size})" else "帖子列表")
                            }
                            when {
                                isForumLoading && topics == null -> {
                                    item(key = "forum_loading") {
                                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                            LoadingIndicator("加载帖子列表中…")
                                        }
                                    }
                                }
                                forumErrorMsg != null && topics == null -> {
                                    item(key = "forum_error") {
                                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                            ErrorRetry(forumErrorMsg!!) { loadForumTopics() }
                                        }
                                    }
                                }
                                topics != null && topics.isEmpty() -> {
                                    item(key = "forum_empty") {
                                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                            EmptyState(
                                                Icons.Default.Forum,
                                                "暂无帖子",
                                                "该分区还没有发布任何帖子"
                                            )
                                        }
                                    }
                                }
                                topics != null -> {
                                    items(topics, key = { "topic_${it.id}" }) { topic ->
                                        LmsForumTopicCard(topic, source, onClick = { onTopicSelected(topic) })
                                    }
                                    if (forumPaging != null && forumPaging.first < forumPaging.second) {
                                        item(key = "forum_more") {
                                            Box(
                                                Modifier.fillMaxWidth()
                                                    .clickable(enabled = !isForumLoading) { loadForumTopics(more = true) }
                                                    .padding(16.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    when {
                                                        isForumLoading -> "加载中…"
                                                        forumErrorMsg != null -> "没加载出来，点这里重试"
                                                        else -> "加载更多帖子"
                                                    },
                                                    fontSize = 14.sp,
                                                    color = MiuixTheme.colorScheme.primary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item { Spacer(Modifier.height(16.dp)) }
                    }
                }
            }
        }
    }
}
// ════════════════════════════════════════
//  详情子组件
// ════════════════════════════════════════

/**
 * 详情页顶部：类型与状态做成标签，标题放大，其余要点（直播的教室和老师、作业的提交与成绩）收成一行小标签。
 * 要点都在这一张卡里，下面紧接着就是正文、录播、附件，不再另起一节纯文字。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityInfoCard(activity: LmsActivity, courseName: String) {
    val (icon, color) = activityTypeVisual(activity.type)
    val cs = MiuixTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp)
            // 活动列表里那张卡长成的（一镜到底）
            .lmsShared(activityCardKey(activity.id), RoundedCornerShape(22.dp))
            .clip(RoundedCornerShape(22.dp))
            .background(com.xjtu.toolbox.ui.components.AppCardColor)
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(color.copy(alpha = 0.16f), Color.Transparent)))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 学堂自动生成的标题（课名 + 教室 + 日期 + 时间段）拆开摆：大标题写日期和时间段，教室做成标签，
        // 下面那行时间就不再重复
        val parts = lmsTitleParts(activity.title, courseName)
        val timed = parts.range != null && parts.month != null && parts.day != null
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(activity.type.displayName(), color, icon)
            activityStatus(activity)?.let { (text, c) -> Pill(text, c) }
            if (timed && parts.rest.isNotEmpty() && activity.liveRoomName.isNullOrBlank()) {
                Pill(parts.rest, cs.onSurfaceVariantSummary, Icons.Default.MeetingRoom)
            }
        }
        Text(
            if (timed) "${parts.month} 月 ${parts.day} 日 · ${parts.range}"
            else lmsShortTitle(activity.title, courseName, activity.type.displayName()),
            fontSize = 20.sp, fontWeight = FontWeight.Bold, color = cs.onSurface,
            // 活动卡上的标题飞到这里（一镜到底）
            modifier = Modifier.sharedText(activityTitleKey(activity.id)),
        )
        val timeLine = lmsActivityTimeLine(activity)
        if (timeLine.isNotEmpty() && !timed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Schedule, null, Modifier.size(15.dp), tint = cs.onSurfaceVariantSummary)
                Spacer(Modifier.width(6.dp))
                Text(timeLine, fontSize = 13.sp, color = cs.onSurfaceVariantSummary)
            }
        }
        val facts = buildList {
            activity.liveRoomName?.takeIf { it.isNotBlank() }?.let { add(it to Icons.Default.MeetingRoom) }
            activity.liveInstructorNames.takeIf { it.isNotEmpty() }?.let { add(it.joinToString("、") to Icons.Default.Person) }
            if (activity.type == LmsActivityType.HOMEWORK) {
                if (activity.submitByGroup) add("小组提交" to Icons.Default.Group)
                if (activity.userSubmitCount > 0) add("已提交 ${activity.userSubmitCount} 次" to Icons.Default.CheckCircle)
                activity.hasScoreCount?.let { add("已批阅 $it 人" to Icons.Default.People) }
                activity.averageScore?.let { add("平均 ${formatScore1f(it)}" to Icons.Default.Analytics) }
                activity.highestScore?.let { add("最高 ${formatScore1f(it)}" to Icons.AutoMirrored.Filled.TrendingUp) }
                activity.lowestScore?.let { add("最低 ${formatScore1f(it)}" to Icons.AutoMirrored.Filled.TrendingDown) }
            }
        }
        if (facts.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                facts.forEach { (text, factIcon) -> Pill(text, cs.onSurfaceVariantSummary, factIcon) }
            }
        }
    }
}

/** 圆角小标签：底色是同色的浅版。 */
@Composable
internal fun Pill(text: String, color: Color, icon: ImageVector? = null) {
    Row(
        Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(color.copy(alpha = 0.13f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(14.dp), tint = color)
            Spacer(Modifier.width(4.dp))
        }
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = color, maxLines = 1)
    }
}

/** 顶部状态标签：直播按学校口径（见 [liveStatusText]），作业看交没交，其余只说结束没有。 */
@Composable
private fun activityStatus(activity: LmsActivity): Pair<String, Color>? {
    val cs = MiuixTheme.colorScheme
    return when {
        activity.type == LmsActivityType.LECTURE_LIVE -> liveStatusText(activity)?.let { text ->
            text to when (activity.liveStatus) {
                "live_in_progress" -> Color(0xFFC62828)
                "replay_unpublished" -> if (activity.liveReplayVideos.any(LmsReplayPlayback::playable)) cs.primary else cs.onSurfaceVariantSummary
                else -> cs.onSurfaceVariantSummary
            }
        }
        activity.type == LmsActivityType.HOMEWORK && activity.userSubmitCount > 0 -> "已提交" to Color(0xFF16A34A)
        activity.isClosed -> "已结束" to cs.onSurfaceVariantSummary
        else -> null
    }
}

@Composable
internal fun UploadCard(
    upload: LmsUpload,
    /** 取数与落盘。 */
    source: LmsSource? = null,
    activityClosed: Boolean = false,
    /**
     * 「这份是不是已经下过了」的查询与打开。`null` = 本端没有登记表（serve 形态）⇒ 与以前一样：
     * 点了就下。
     *
     * 给了它就先把这一格填上（见 `LaunchedEffect`）：已经下过的附件不再重复下载 —— 那会在
     * `Download/XJTUToolBox/课程/` 里叠出一份同名的 `(1)`、`(2)`；点一下直接打开，
     * 打开走的正是「我的-下载管理」里那一格的同一条路。
     */
    files: DownloadedFilesHost? = null,
) {
    val isImage = upload.type.startsWith("image", ignoreCase = true)
    var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var isDownloading by remember { mutableStateOf(false) }
    // 已经下过的那一份；null = 没下过 / 还不知道
    var saved by remember(upload.id, upload.name) { mutableStateOf<DownloadedFile?>(null) }
    // 查过一次就不再查：每次重组都问一遍登记表，滑一下列表就是几十次 IO
    var lookupDone by remember(upload.id, upload.name) { mutableStateOf(files == null) }
    val scope = rememberCoroutineScope()
    // 预览按两倍屏宽解：放大看得清，又不至于把手机原图整张解进内存
    val previewWidthPx = (androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width * 2).coerceIn(1, 3200)

    LaunchedEffect(upload.id, upload.name, files) {
        if (files == null) return@LaunchedEffect
        saved = runCatching { files.findDownloaded(upload.name, upload.size) }.getOrNull()
        lookupDone = true
    }

    /** 一次点击要做的取数 / 落盘：同一时刻只跑一个，出错弹提示，结束一定放开按钮（不会卡在「下载中」）。 */
    fun runOnce(what: String, block: suspend () -> Unit) {
        if (isDownloading) return
        isDownloading = true
        scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(e, what))
            } finally {
                isDownloading = false
            }
        }
    }

    fun save() = runOnce("下载") {
        val result = source!!.saveDownload(LmsDownloadJob(name = upload.name, mimeType = upload.type, folder = "", upload = upload))
        // 刚落盘这一份就记下来：再点一次应当打开它，而不是又下一份 (1)
        if (result == LmsDownloadResult.Ok) {
            saved = runCatching { files?.findDownloaded(upload.name, upload.size) }.getOrNull()
        }
        showBriefMessage(downloadToast(result))
    }

    // 图片预览：全屏、可缩放，底部能直接保存
    previewBitmap?.let { bitmap ->
        UploadImagePreview(
            bitmap = bitmap,
            name = upload.name,
            canSave = source?.supportsDownload == true && saved == null,
            saving = isDownloading,
            onSave = ::save,
            onDismiss = { previewBitmap = null },
        )
    }

    Card(
        onClick = {
            // 已经下过：点一下就打开，既不重复下载，也不受「活动已结束，学堂关了下载」影响
            // —— 文件早就在本机了，跟学堂关不关没关系。
            saved?.let { already ->
                files?.open(already)
                return@Card
            }
            if (activityClosed) {
                showBriefMessage("活动已结束，学堂已关闭下载")
                return@Card
            }
            if (isImage && source != null) {
                val wantWidth = previewWidthPx
                runOnce("预览") {
                    val bytes = source.uploadBytes(upload)
                    previewBitmap = bytes?.let { decodeImageForWidth(it, wantWidth) }
                    if (previewBitmap == null) showBriefMessage("无法预览")
                }
            } else if (source?.supportsDownload == true) {
                save()
            }
        },
        pressFeedbackType = PressFeedbackType.Sink,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(fileTypeIcon(upload.type), null, tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(upload.name, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // 下过的那份写一句「已下载」，比只换个图标更明白：点它是打开，不是再下一份
                if (saved != null) {
                    Text("已下载", fontSize = 12.sp, color = Color(0xFF22C55E))
                } else if (upload.readableSize.isNotEmpty()) {
                    Text(upload.readableSize, fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            if (isDownloading) {
                CircularProgressIndicator(size = 20.dp, strokeWidth = 2.dp)
            } else if (saved != null) {
                // 已经下过：图标换成「打开」，点一下就走「我的-下载管理」里那同一条 ACTION_VIEW
                Icon(Icons.Default.OpenInNew, null, tint = Color(0xFF22C55E))
            } else if (source != null && (if (isImage) source.supportsImagePreview else source.supportsDownload)) {
                // 只有真能取字节时才画那个图标：取不到还画一个下载/放大图标，就是许一个点了不会动的东西
                // （serve 形态不端附件的三个地址）
                Icon(
                    if (isImage) Icons.Default.ZoomIn else Icons.Default.Download,
                    null, tint = MiuixTheme.colorScheme.primary
                )
            } else if (!lookupDone) {
                // 还在查「是不是已经下过」，先转一下，别把下载图标亮出来骗人点
                CircularProgressIndicator(size = 20.dp, strokeWidth = 2.dp)
            }
        }
    }
}
/** 附件图片的全屏预览：黑底，双指缩放 / 双击放大，左上角关闭，底部「保存」（没下过、本端能下时）。 */
@Composable
private fun UploadImagePreview(
    bitmap: ImageBitmap,
    name: String,
    canSave: Boolean,
    saving: Boolean,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            com.xjtu.toolbox.ui.components.ZoomableBox(Modifier.fillMaxSize(), key = bitmap, onTap = onDismiss) { zoom ->
                Image(bitmap = bitmap, contentDescription = name, contentScale = ContentScale.Fit, modifier = zoom)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.statusBarsPadding().padding(8.dp)) {
                Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
            }
            if (canSave) top.yukonga.miuix.kmp.basic.Button(
                onClick = onSave,
                enabled = !saving,
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(24.dp),
            ) {
                if (saving) CircularProgressIndicator(size = 18.dp, strokeWidth = 2.dp)
                else Text("保存", color = MiuixTheme.colorScheme.onPrimary)
            }
        }
    }
}

/**
 * 作业基本信息：截止时间、剩余时间、提交次数、取分规则。
 *
 * 这些字段上游一直有（deadline / submit_times / score_rule 等），此前没解析也没展示，
 * 学生看不到「什么时候截止、还能交几次」——恰恰是最该先看到的东西。
 */
@Composable
internal fun HomeworkMetaCard(activity: LmsActivity) {
    val deadline = activity.deadline
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Schedule,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MiuixTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (deadline.isNullOrBlank()) "未设置截止时间"
                    else "截止 " + formatLmsTime(deadline),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.width(8.dp))
                val remain = deadline?.let { remainingLabel(it) }
                if (activity.isClosed) {
                    Text("已关闭", fontSize = 12.sp, color = MiuixTheme.colorScheme.error)
                } else if (remain != null) {
                    Text(
                        remain,
                        fontSize = 12.sp,
                        color = if (remain == "已过期") MiuixTheme.colorScheme.error
                        else MiuixTheme.colorScheme.primary,
                    )
                }
            }

            val extras = buildList {
                // 跨模块无法 smart cast：先落成本地 val
                val submitTimes = activity.submitTimes
                when {
                    activity.nonSubmitTimes -> add("提交次数不限")
                    submitTimes != null && submitTimes > 0 -> add("最多提交 $submitTimes 次")
                }
                if (activity.userSubmitCount > 0) add("已提交 " + activity.userSubmitCount + " 次")
                // 只留跟"我还能不能交、交过几次"直接相关的。
                // 取分规则/可撤回/提交形式这类对学生是套话，占位置不提供决策依据。
            }
            if (extras.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    extras.joinToString(" · "),
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}
/** 没有任何提交记录时的明确说明，避免和「加载失败」混淆 */
@Composable
private fun NoSubmissionCard(closed: Boolean) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                Icons.Default.AssignmentLate,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (closed) "这次作业你没有提交记录" else "还没有提交记录",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/**
 * 「去提交作业」：把学堂官方的 h5 提交页打开，提交本身在官方页里做。
 *
 * 地址里那个 committerId（个人作业 = 登录者 id）要现问一次 `/user/index`，所以**进页面时先问好**，
 * 点击时全程同步 —— 一是点击里不该卡一下再跳，二是 `:web` 那端的 `window.open` 丢了用户手势会被
 * 浏览器拦掉。问不到（或本端没有这个接口）就退回作业详情页：官方那页自己会给提交入口，
 * 多一次点击，但不拿猜出来的号去拼一个 404。
 */
@Composable
private fun OpenOfficialPageButton(
    text: String,
    source: LmsSource,
    activity: LmsActivity,
    onOpenUrl: (String) -> Unit,
) {
    // 分组作业的 committerId 就在详情里（groupId），只有个人作业才需要问这一次
    var myUserId by remember(activity.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(source, activity.id, activity.submitByGroup) {
        myUserId = if (activity.submitByGroup) null else source.currentUserIdOrNull()
    }

    Button(
        onClick = { onOpenUrl(lmsHomeworkSubmissionUrl(activity, myUserId)) },
        colors = ButtonDefaults.buttonColorsPrimary(),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Icon(Icons.Default.Upload, null, Modifier.size(18.dp), tint = MiuixTheme.colorScheme.onPrimary)
        Spacer(Modifier.width(6.dp))
        Text(text, color = MiuixTheme.colorScheme.onPrimary)
    }
}

/** [LmsSource.currentUserId] 的「取不到就当没有」包装：拼地址这一步失败不该拦住页面。 */
private suspend fun LmsSource.currentUserIdOrNull(): Int? =
    runCatching { currentUserId() }.onFailure { Log.w(TAG, "currentUserId failed", it) }.getOrNull()
/** 四舍五入保留一位小数，跨端可用（不依赖 JVM 的 `String.format`）。 */
private fun formatScore1f(value: Double): String {
    val tenths = (value * 10.0).roundToLong()
    return "${tenths / 10}.${tenths % 10}"
}

/** 交过的作业记下截止与最后一次提交的时刻，给学期总结用（详情本来就带提交列表，不额外请求）。 */
private fun recordSubmission(a: LmsActivity, courseName: String) {
    if (a.type != LmsActivityType.HOMEWORK) return
    val submitted = a.submissionList?.list.orEmpty().filter { !it.isDraft }
        .mapNotNull { s -> s.submittedAt?.let(::lmsInstant) }.maxOrNull() ?: return
    val deadline = (a.deadline ?: a.endTime)?.let(::lmsInstant)
    runCatching {
        com.xjtu.toolbox.util.LmsSubmitLog.record(
            a.id,
            com.xjtu.toolbox.util.LmsSubmitRecord(courseName, a.title, deadline?.toEpochMilliseconds(), submitted.toEpochMilliseconds()),
        )
    }
}

/** 距截止还剩多久；已过返回「已过期」。 */
private fun remainingLabel(deadlineRaw: String): String? {
    val deadline = lmsInstant(deadlineRaw) ?: return null
    val now = Clock.System.now()
    if (deadline < now) return "已过期"
    val minutes = (deadline - now).inWholeMinutes
    return when {
        minutes < 60 -> "剩 " + minutes + " 分钟"
        minutes < 60 * 24 -> "剩 " + (minutes / 60) + " 小时"
        else -> "剩 " + (minutes / (60 * 24)) + " 天"
    }
}
@Composable
private fun SubmissionCard(
    sub: LmsSubmissionItem,
    source: LmsSource?,
    activityClosed: Boolean = false,
    /** 已下载文件的登记表：附件卡据此把「再下一份」改成「打开」。见 [UploadCard]。 */
    files: DownloadedFilesHost? = null,
) {
    val scope = rememberCoroutineScope()
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // 草稿要压过 status：上游 status 可能仍是 submitted，
                    // 但 is_draft=true 意味着实际没交出去
                    val statusColor = when {
                        sub.isDraft -> Color(0xFFFF9800)
                        sub.status == "graded" -> Color(0xFF4CAF50)
                        sub.status == "submitted" -> MiuixTheme.colorScheme.primary
                        sub.status == "returned" -> Color(0xFFFF9800)
                        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                    }
                    Text(sub.statusLabel, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = statusColor)
                    if (sub.isResubmitted) {
                        Spacer(Modifier.width(8.dp))
                        Text("(重新提交)", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                }
                Text(sub.scoreDisplay, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MiuixTheme.colorScheme.primary)
            }

            val submittedAt = sub.submittedAt
            if (submittedAt != null) {
                Spacer(Modifier.height(4.dp))
                Text("提交于 ${formatLmsTime(submittedAt)}", fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }

            if (sub.content.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(sub.content, fontSize = 13.sp, maxLines = 5, overflow = TextOverflow.Ellipsis)
            }

            if (sub.instructorComment.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.AutoMirrored.Filled.Comment, null, Modifier.size(14.dp), tint = Color(0xFFFF9800))
                    Spacer(Modifier.width(4.dp))
                    Text("教师评语: ${sub.instructorComment}", fontSize = 13.sp, color = Color(0xFFFF9800))
                }
            }

            // 批改附件
            val correctUploads = sub.submissionCorrect.uploads
            if (correctUploads.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("批改附件", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                correctUploads.forEach { upload ->
                    UploadCard(upload, source, activityClosed = activityClosed, files = files)
                }
            }

            // 提交附件
            if (sub.uploads.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("提交附件", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                sub.uploads.forEach { upload ->
                    UploadCard(upload, source, activityClosed = activityClosed, files = files)
                    // 「下载批改版」要真能把文件落下来（`attachmentUrl` 只有 `:data` 那条链给得出）：
                    // 本端没有下载那一档时（serve 形态，source 为 null）连这个按钮都不画
                    val jobSource = source
                    if (upload.attachmentUrl.isNotEmpty() && jobSource != null) {
                        var downloadingMarked by remember { mutableStateOf(false) }
                        com.xjtu.toolbox.ui.components.TextLink(
                            text = if (downloadingMarked) "正在下载批改版…" else "下载批改版",
                            enabled = !downloadingMarked,
                            onClick = {
                                downloadingMarked = true
                                scope.launch {
                                    val markedName = upload.name.substringBeforeLast('.', upload.name) +
                                        "_批改版." + upload.name.substringAfterLast('.', "bin")
                                    val result = jobSource.saveDownload(
                                        LmsDownloadJob(name = markedName, mimeType = upload.type, folder = "", url = upload.attachmentUrl)
                                    )
                                    downloadingMarked = false
                                    showBriefMessage(
                                        when (result) {
                                            LmsDownloadResult.Ok -> "批改版已保存到下载管理"
                                            LmsDownloadResult.Forbidden -> "活动已结束，学堂已关闭下载"
                                            LmsDownloadResult.Failed -> "批改版下载失败"
                                        }
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

/** 下载队列里「还没下完」的状态（等待、下载中、暂停）。 */
private val ReplayActiveStates = setOf("pending", "downloading", "paused")

private fun LazyListScope.replayItems(
    keyPrefix: String,
    heading: String,
    title: String,
    videos: List<LmsReplayVideo>,
    headers: Map<String, String>,
    downloadStates: Map<String, String>,
    downloadKey: (LmsReplayVideo) -> String?,
    enqueueDownload: ((LmsReplayVideo, String) -> Unit)?,
    onPlayVideo: (VideoPlayRequest) -> Unit,
) {
    // 一节课的几路回放收在同一张卡里：卡头是「多机位播放」，下面每路一行，点整行播放、右边只留下载
    item(key = "${keyPrefix}_group") {
        val dual = LmsReplayPlayback.dual(title, videos, headers)
        val cs = MiuixTheme.colorScheme
        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("$heading · ${videos.size} 路", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cs.onSurface,
                    modifier = Modifier.weight(1f))
                if (dual != null) {
                    Row(
                        Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(cs.primary)
                            .clickable { onPlayVideo(dual) }.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp), tint = cs.onPrimary)
                        Spacer(Modifier.width(4.dp))
                        Text("多机位播放", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = cs.onPrimary)
                    }
                }
            }
            videos.forEachIndexed { index, video ->
                if (index > 0) Box(Modifier.padding(start = 68.dp).fillMaxWidth().height(0.5.dp).background(cs.onSurface.copy(alpha = 0.08f)))
                val key = downloadKey(video)
                ReplayVideoRow(
                    video,
                    downloadState = key?.let { downloadStates[it] },
                    onDownload = enqueueDownload?.takeIf { key != null }?.let { enqueue ->
                        { enqueue(video, title) }
                    },
                ) {
                    val playback = LmsReplayPlayback.single(title, video, headers)
                    if (playback != null) onPlayVideo(playback) else showBriefMessage("暂无可播放的回放地址")
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/** 回放卡里的一路：摄像机 / 屏幕图标、名字、大小与主音源；点整行播放，右边只有下载。 */
@Composable
private fun ReplayVideoRow(
    video: LmsReplayVideo,
    /** 这路回放在下载队列里的状态；null = 没排过（或失败、取消了，可以再下）。 */
    downloadState: String? = null,
    onDownload: (() -> Unit)? = null,
    // onPlay 必须是最后一个参数：调用方用尾随 lambda 传它
    onPlay: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val screen = "屏幕" in video.readableLabel || "电脑" in video.readableLabel
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(if (screen) Icons.AutoMirrored.Filled.ScreenShare else Icons.Default.Videocam, null, tint = cs.primary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(video.readableLabel, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (video.readableSize.isNotEmpty()) {
                    Text(video.readableSize, fontSize = 12.sp, color = cs.onSurfaceVariantSummary)
                }
                // 不要把 mute 显示成「静音」：mute 是「多机位同放时该路要静音」的播放提示（避免回声），
                // 单独播放这一路是有声音的。真正有信息量的是哪一路被标为推荐音源。
                if (video.isBestAudio) Text("主音源", fontSize = 12.sp, color = cs.primary)
            }
        }
        // 只有拿得到可直接 GET 的地址才给下载入口；已经在队列里的：下完了打勾，还在下的转圈
        when {
            downloadState == "completed" -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.DownloadDone, contentDescription = "已下载", tint = cs.onSurfaceVariantSummary)
            }
            downloadState in ReplayActiveStates -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(size = 18.dp, strokeWidth = 2.dp)
            }
            onDownload != null -> IconButton(onClick = onDownload) {
                Icon(Icons.Default.Download, contentDescription = "下载", tint = cs.primary)
            }
        }
    }
}
/** HLS 直播流卡片 */
@Composable
private fun LiveStreamCard(stream: LmsLiveStream, onPlay: () -> Unit) {
    Card(
        onClick = onPlay,
        pressFeedbackType = PressFeedbackType.Sink,
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (stream.isInstructor) Icons.Default.Videocam else Icons.AutoMirrored.Filled.ScreenShare,
                null, tint = Color(0xFFC62828), modifier = Modifier.size(32.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stream.readableLabel, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("HLS 直播", fontSize = 12.sp, color = Color(0xFFC62828))
                    // 同上：直播流的 mute 也是多路同放时的静音提示
                    if (!stream.mute) {
                        Text("含音频", fontSize = 12.sp, color = MiuixTheme.colorScheme.primary)
                    }
                }
            }
            Icon(Icons.Default.PlayArrow, null, tint = Color(0xFFC62828))
        }
    }
}
/** 还没结束的直播状态：这时不找录播。 */
private val LiveNotEnded = setOf("live_unopened", "live_in_progress")

/**
 * 直播状态的说法，口径同新站直播页（`resolveLectureLiveView`）。
 * `replay_unpublished` 是下课后的常态、录播照样能看，不是「未发布」；认不出的状态按新站当「加载失败」。
 */
private fun liveStatusText(activity: LmsActivity): String? = when (activity.liveStatus) {
    null, "" -> null
    "live_unopened" -> "未开始"
    "live_in_progress" -> "直播中"
    "stopped", "replay_waiting_process" -> "已结束，录播等待转码"
    "replay_processing" -> "已结束，录播转码中"
    "replay_process_fail" -> "录播处理失败"
    "replay_deleted" -> "录播已删除"
    "replay_unpublished" -> when {
        activity.liveReplayVideos.isEmpty() -> "录播已删除"
        activity.liveReplayVideos.none(LmsReplayPlayback::playable) -> "已结束，这条直播没有录播地址"
        else -> "已结束，可看录播"
    }
    else -> "录播加载失败"
}

private fun String?.toInstantOrNull(): kotlin.time.Instant? =
    this?.let { runCatching { kotlin.time.Instant.parse(it) }.getOrNull() }

/** 直播没有录播时，指向课件里同一节课的课堂录播。 */
@Composable
private fun LessonReplayCard(lesson: LmsActivity, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PlayCircle, null, Modifier.size(28.dp), tint = MiuixTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("看这节课的录播", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(lesson.title, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
    }
}
