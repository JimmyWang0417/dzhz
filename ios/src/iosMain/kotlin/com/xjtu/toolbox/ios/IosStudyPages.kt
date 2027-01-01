package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.IosPublicHttp
import com.xjtu.toolbox.campus.textbookLibrary
import com.xjtu.toolbox.campus.textbooks
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.DemoTextbooks
import com.xjtu.toolbox.jiaocai.JiaocaiTermTextbook
import com.xjtu.toolbox.jiaocai.JiaocaiTermTextbooks
import com.xjtu.toolbox.jiaocai.MobileTextbookPage
import com.xjtu.toolbox.jiaocai.MobileTextbookReader
import com.xjtu.toolbox.jiaocai.TextbookScreen
import com.xjtu.toolbox.jiaocai.currentTermTextbooks
import com.xjtu.toolbox.jiaocai.importShelfPdf
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.lms.LmsScreen
import com.xjtu.toolbox.lms.LocalLmsRoute
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.media.DownloadManagerScreen
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.MobileTextbookEntry
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.toPaddingValues
import com.xjtu.toolbox.zyxf.ZyxfApi
import com.xjtu.toolbox.zyxf.ZyxfBrowseHost
import com.xjtu.toolbox.zyxf.ZyxfBrowseScreen
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import com.xjtu.toolbox.zyxf.ZyxfLocalFile
import com.xjtu.toolbox.zyxf.ZyxfTransfer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.xjtu.toolbox.main.PageFrame
import com.xjtu.toolbox.main.StudyTab
import com.xjtu.toolbox.main.ZyxfRoutePage
import io.github.dzhz.ui.glass.live.SearchBar
import io.github.dzhz.ui.glass.live.rememberGlassSearchBarState
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.zyxf.ZyxfTopBarSortChips
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 演示账号没有数据的页，给一句说明和返回。 */
@Composable
private fun IosStudyUnavailable(title: String, onBack: (() -> Unit)?) {
    PageScaffold(title = title, onBack = onBack) { page ->
        Box(Modifier.fillMaxSize().padding(page.toPaddingValues())) { EmptyState(DEMO_UNAVAILABLE) }
    }
}

// ── 思源学堂 ──────────────────────────────────────────────

@Composable
internal fun IosLmsPage(context: IosPageContext, route: AppRoute.Lms) {
    val demo = context.demo
    if (demo != null) {
        LmsScreen(
            source = demo.lms,
            initialCourseId = route.courseId,
            initialActivityId = route.activityId,
            initialBulletinId = route.bulletinId,
            initialMessages = route.messages,
            onBack = context.back,
        )
        return
    }
    IosSiteGate(context, LoginType.LMS) { session ->
        val workspace = context.workspace
        val study = remember(session) { workspace.study }
        val source = study.lms ?: return@IosSiteGate
        val hints = remember { keyValueStore("feature_hints") }
        // 登录失效后要能回到同一门课、同一个活动
        CompositionLocalProvider(LocalLmsRoute provides route) {
            LmsScreen(
                source = source,
                initialCourseId = route.courseId,
                initialActivityId = route.activityId,
                initialBulletinId = route.bulletinId,
                initialMessages = route.messages,
                onBack = context.back,
                cacheStore = remember(workspace) { StoreLmsCache(workspace.cache, Dispatchers.IO) },
                showFirstUseHint = !hints.getBoolean(LMS_HINT_SHOWN, false),
                onFirstUseHintRead = { hints.putBoolean(LMS_HINT_SHOWN, true) },
                onAskAgent = if (!iosSettings.agentEnabled) null else { forward -> forwardToAgent(context, forward) },
                onOpenUrl = context::openWeb,
                classroomPlayer = { task, close -> IosLessonPlayer(workspace, task, close) },
                files = study.files,
                videoPlayer = remember(workspace) { IosVideoPlayer(ownsAccount = workspace::isCurrent) },
                // 交完就退回待办时页面已经没了，复查要能继续，到换账号为止
                homeworkScope = workspace.scope,
                onHomeworkSubmitted = { course, activity ->
                    withContext(Dispatchers.IO) {
                        session.publishHomework { LmsDueStore.confirmSubmitted(session.accountId, course, activity) }
                    }
                },
            )
        }
    }
}

private const val LMS_HINT_SHOWN = "lms_hint_shown"

/** 问题填进小岱的输入框，页面内容挂成附带，由用户自己点发送。 */
private fun forwardToAgent(context: IosPageContext, forward: AgentForward) {
    AgentPendingPrompt.set(forward.text, snapshot = forward.snapshot, draftOnly = true, label = forward.label)
    context.open(AppRoute.Agent)
}

// ── 教材 ──────────────────────────────────────────────────

/** 「教材查询」与「教材全文」两个入口，同一页，开场停在不同的标签。 */
@Composable
internal fun IosTextbookPage(context: IosPageContext, route: AppRoute) {
    val demo = context.demo
    if (demo != null) {
        IosDemoTextbooks(context, demo)
        return
    }
    // 进来时没网就不等登录：书架上导入的 PDF 离线也能看。只看进来那一刻，中途来网不换页
    val offline = remember { IosNetwork.online.value == false }
    if (context.session == null || offline) {
        IosTextbooks(context, route, session = null)
    } else {
        IosSiteGate(context, LoginType.JIAOCAI) { session -> IosTextbooks(context, route, session) }
    }
}

@Composable
private fun IosTextbooks(context: IosPageContext, route: AppRoute, session: IosCampusSession?) {
    val entry = remember(route, session) { MobileTextbookEntry(route, hasCredentials = session != null, navigate = context.open) }
    val cache = context.workspace.cache
    MobileTextbookPage(
        catalog = remember(session) { session?.textbooks() },
        library = remember(session) { session?.textbookLibrary() },
        localPdf = remember(session) { IosLocalPdfStore() },
        shelf = iosTextbookShelf,
        cache = cache,
        termTextbooks = remember(cache) {
            object : JiaocaiTermTextbooks {
                override suspend fun currentTerm(): List<JiaocaiTermTextbook> =
                    withContext(Dispatchers.IO) { cache.currentTermTextbooks() }
            }
        },
        libraryKey = session?.let { ":${it.epoch}" }.orEmpty(),
        initialTab = entry.initialTab,
        authExpiredRoute = route,
        onBack = context.back,
        onOpenBook = entry.onOpenBook,
        importPicker = { shelf ->
            val scope = rememberCoroutineScope()
            val launchPicker: () -> Unit = {
                scope.launch { importShelfPdf(errorMessage = { (it as? IosPdfException)?.message }) { importIosPdf(shelf) } }
            }
            launchPicker
        },
    )
}

@Composable
private fun IosDemoTextbooks(context: IosPageContext, demo: DemoScheduleHost) {
    val textbooks = remember(demo) { DemoTextbooks(demo) }
    TextbookScreen(
        source = textbooks,
        termTextbooks = textbooks,
        onBack = context.back,
        onOpenBook = { ssno, title -> context.open(AppRoute.Jiaocai1Reader(ssno, title)) },
        onUnavailableLibrary = { showBriefMessage(DEMO_UNAVAILABLE) },
    )
}

/** 阅读器。本机导入的 PDF 不登录、不联网。 */
@Composable
internal fun IosTextbookReaderPage(context: IosPageContext, route: AppRoute.Jiaocai1Reader) {
    if (context.demo != null) {
        IosStudyUnavailable(route.title.ifBlank { IosStrings.current.studyTextbookFallback }, context.back)
        return
    }
    MobileTextbookReader(
        route = route,
        localPdf = remember(route.ssno) { IosLocalPdfStore() },
        shelf = iosTextbookShelf,
        onBack = context.back,
    ) { show ->
        IosSiteGate(context, LoginType.JIAOCAI) { session -> show(remember(session) { session.textbookLibrary() }) }
    }
}

// ── 学辅 ──────────────────────────────────────────────────

/** 第一次上屏才发请求。底栏那格和压栈的页各有一份，[key] 不能重。 */
@Composable
private fun rememberZyxfModel(workspace: IosWorkspace, key: String): ZyxfBrowseViewModel {
    val study = remember(workspace) { workspace.study }
    return viewModel(key = key) {
        ZyxfBrowseViewModel(IosZyxfHost(study.files))
    }
}

/** 学辅在底栏上：搜索框和排序在外壳的顶栏里。演示账号没有这份数据。 */
@Composable
internal fun rememberIosStudyTab(context: IosPageContext): StudyTab {
    if (context.demo != null) return StudyTab(
        searchBar = {},
        canScroll = { false },
        page = { frame -> Box(Modifier.fillMaxSize().padding(top = frame.topPadding)) { EmptyState(DEMO_UNAVAILABLE) } },
    )
    val vm = rememberZyxfModel(context.workspace, "zyxf-tab")
    val searchState = rememberGlassSearchBarState(expanded = true)
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 在这一层读：顶栏是子组合，这样排序不会拿到旧的选中态
    val searching = vm.searching
    return StudyTab(
        searchBar = { collapsed ->
            Column {
                SearchBar(
                    state = searchState,
                    query = vm.query,
                    onQueryChange = vm::updateQuery,
                    onExpandedChange = {},
                    showCancel = false,
                    requestFocusOnExpand = false,
                    placeholder = IosStrings.current.studySearchPlaceholder,
                    cancelText = IosStrings.current.commonCancel,
                    clearDescription = IosStrings.current.studyClearSearch,
                    dark = LocalIsDarkTheme.current,
                    onSearch = {
                        vm.runSearch()
                        focus.clearFocus(force = true)
                        keyboard?.hide()
                    },
                    shadowProgress = collapsed,
                )
                // 检索中排序让位给结果
                if (!searching) ZyxfTopBarSortChips(sort = vm.sort, desc = vm.desc, onPick = vm::pickSort)
            }
        },
        canScroll = { vm.entries.isNotEmpty() },
        page = { frame -> IosZyxfContent(context, vm, frame, searchInTopBar = true) },
    )
}

/** 移出底栏的学辅。 */
@Composable
internal fun IosZyxfPage(context: IosPageContext) = ZyxfRoutePage(context.back) { frame ->
    if (context.demo != null) {
        Box(Modifier.fillMaxSize().padding(top = frame.topPadding)) { EmptyState(DEMO_UNAVAILABLE) }
    } else {
        IosZyxfContent(context, rememberZyxfModel(context.workspace, "zyxf"), frame, searchInTopBar = false)
    }
}

@Composable
private fun IosZyxfContent(context: IosPageContext, vm: ZyxfBrowseViewModel, frame: PageFrame, searchInTopBar: Boolean) {
    ZyxfBrowseScreen(
        vm = vm,
        contentPadding = PaddingValues(bottom = frame.bottomPadding),
        scrollBehavior = frame.scrollBehavior,
        contentTopPadding = frame.topPadding,
        searchInTopBar = searchInTopBar,
        onLocateDownload = { ref -> context.open(AppRoute.DownloadManager(focusFileUri = ref)) },
    )
}

private class IosZyxfHost(private val files: IosFiles) : ZyxfBrowseHost {
    /** 不带 Cookie、不跟跳转的公共连接。 */
    private val transfer = ZyxfTransfer(IosPublicHttp.client)

    override val io: CoroutineDispatcher = Dispatchers.IO
    override suspend fun list(folderId: Int, sort: ZyxfApi.Sort, desc: Boolean) = transfer.list(folderId, sort, desc)
    override suspend fun search(keyword: String) = transfer.search(keyword)
    override suspend fun download(entry: ZyxfApi.Entry): String =
        files.download(DownloadedFile.CATEGORY_ZYXF, zyxfFileId = entry.id) { write ->
            transfer.download(entry.id, write).let { IosReceived(it.name, it.mime, it.size) }
        }.uri

    override fun downloadedFiles(): List<ZyxfLocalFile> =
        files.records().filter { it.category == DownloadedFile.CATEGORY_ZYXF }
            .map { ZyxfLocalFile(id = it.zyxfFileId, name = it.name, size = it.size, ref = it.uri) }

    override fun openDownloaded(ref: String): Boolean = files.openUri(ref)

    override val share: ((entry: ZyxfApi.Entry, ref: String) -> Unit) = { _, ref -> files.shareUri(ref) }
}

// ── 下载管理 ──────────────────────────────────────────────

@Composable
internal fun IosDownloadsPage(context: IosPageContext, route: AppRoute.DownloadManager) {
    val workspace = context.workspace
    val study = remember(workspace) { workspace.study }
    val replays = study.replays
    if (replays == null) {
        IosStudyUnavailable(IosStrings.current.studyDownloadsTitle, context.back)
        return
    }
    var playing by remember(replays) { mutableStateOf<VideoPlayRequest?>(null) }
    val player = remember(replays) { IosVideoPlayer(ownsAccount = workspace::isCurrent, allowLocal = replays::canPlay) }
    DownloadManagerScreen(
        host = replays.host,
        onBack = context.back,
        dirInfo = iosDownloadDirInfo,
        files = study.files,
        onPlayTask = { task ->
            val request = replays.playback(task)
            if (request == null) showBriefMessage(IosStrings.current.commonFileMissingLocal) else playing = request
        },
        focusFileUri = route.focusFileUri,
    )
    playing?.let { request -> player.Play(request) { playing = null } }
}
