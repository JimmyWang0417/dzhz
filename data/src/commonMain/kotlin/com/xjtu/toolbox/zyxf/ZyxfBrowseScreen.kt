package com.xjtu.toolbox.zyxf

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.layout.ContentScale
import com.xjtu.toolbox.ui.components.pageBackgroundColor
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween

import com.xjtu.toolbox.ui.components.AppChipTabRow
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 仲英学辅资料站的原生浏览页。
 *
 * 取代原来把整个 zyxf.top 塞进 WebView 的做法：列表、检索、下载都走它的公开只读接口
 * （[ZyxfApi]），排版用 MIUIX，和应用其余部分一致。
 *
 * ### 一条纪律：不预取
 * 资料站的签名链**按 IP 限流**（每分钟 60 次、每小时 240 次）。网页版天然安全，
 * 因为用户点一次才请求一次；原生端一旦做"列表页预取缩略图/预热直链"，一屏就能打爆，
 * 而且打爆的是**别人的**服务。所以这里严格保持"一次交互一次请求"，
 * 目录内容按需拉、直链点了才要；关键词输入停止 500ms 后才检索，不预取下载地址。
 *
 * 预览另见 [ZyxfPreviewSheet]：那一层的渲染借阿里云 IMM，不自己造。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun ZyxfBrowseScreen(
    vm: ZyxfBrowseViewModel,
    /** 预览怎么做：手机在 WebView 里渲染，桌面应用内看图 / 文本、其余交给系统程序。 */
    preview: ZyxfPreviewHost,
    /** 列表头部的搜索输入；手机传 COUI 搜索胶囊。 */
    searchField: @Composable (query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit) -> Unit =
        { query, onQueryChange, onSearch -> ZyxfSearchField(query, onQueryChange, onSearch) },
    onBack: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** 宿主的折叠标题栏。列表滚动要驱动它，否则大标题永远不收。 */
    scrollBehavior: com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior? = null,
    /** 宿主玻璃顶栏的高度：列表铺到顶栏下面，这段留白放进列表的 contentPadding。经典风格为 0。 */
    contentTopPadding: androidx.compose.ui.unit.Dp = 0.dp,
    /** 顶栏是否已经承载搜索（学辅 tab）。true 时列表顶部不再重复一只搜索框。 */
    searchInTopBar: Boolean = false,
    onLocateDownload: ((String) -> Unit)? = null,
) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val visible = com.xjtu.toolbox.ui.components.LocalPageVisible.current.value
    LaunchedEffect(visible) {
        if (!visible) {
            // 离开这一页只释放输入：查询词留给 ViewModel，回来时按原样重跑检索，
            // 不在这里 clearSearch()——那会顺手多发一次目录请求，而资料站是按 IP 限流的。
            focus.clearFocus(force = true)
            keyboard?.hide()
            vm.cancelPendingSearch()
        } else if (vm.query.isNotBlank()) {
            vm.runSearch()
        }
    }
    LaunchedEffect(visible, vm) {
        if (visible && onLocateDownload != null) vm.refreshDownloadedFiles()
    }
    val stack = vm.stack
    val entries = vm.entries
    val searching = vm.searching
    // 长按的那一项（#200）；非 null 时弹操作菜单
    var menuEntry by remember { mutableStateOf<ZyxfApi.Entry?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(vm.loading) { if (!vm.loading) refreshing = false }
    // 每一级目录各记一份滚动位置：退回上一级时停在原处，刚才点开的那张文件夹卡片还在屏幕上，
    // 收回去的过渡才有落点
    val folderScroll = remember { HashMap<Int, Pair<Int, Int>>() }
    // 进出过文件夹之后，新出来的那一页不再演列表的入场动画：那一刻在演的是文件夹卡片的连续过渡
    val firstFolder = remember { stack.lastOrNull()?.id }
    val folderNavigated = remember { booleanArrayOf(false) }
    if (stack.lastOrNull()?.id != firstFolder) folderNavigated[0] = true
    // 第一次上屏才发目录请求（ViewModel 可能提前建在宿主层，见 ensureStarted）
    LaunchedEffect(vm) { vm.ensureStarted() }
    // 上次没拉成（比如当时没网），再进这一页就自己重试，不用非得下拉
    LaunchedEffect(Unit) { if (vm.error != null && !vm.loading) vm.reload() }
    com.xjtu.toolbox.ui.components.ReportToPidai("学辅资料", hint = "要我帮你从这里挑复习资料吗？") {
        if (vm.loading && entries.isEmpty()) return@ReportToPidai null
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            if (searching) filter("搜索", vm.query)
            else filter("目录", stack.joinToString(" / ") { it.name })
            filter("排序", vm.sort.label)
            vm.previewing?.let { note("正在预览：${it.name}") }
            val folders = entries.filter { it.isFolder }
            val files = entries.filterNot { it.isFolder }
            if (folders.isNotEmpty()) section("文件夹", folders, max = 20) { it.name }
            if (files.isNotEmpty()) section("文件", files, max = 30) {
                if (it.path.isNotBlank()) "${it.name}（${it.path}）" else it.name
            }
        }
    }

    val isWide = com.xjtu.toolbox.ui.isWideLayout()
    fun locateDownload(entry: ZyxfApi.Entry): (() -> Unit)? {
        val locate = onLocateDownload ?: return null
        val ref = vm.downloadLocation(entry) ?: return null
        return { vm.previewing = null; locate(ref) }
    }
    fun openEntry(entry: ZyxfApi.Entry) {
        if (entry.isFolder) {
            vm.openFolder(entry)
            return
        }
        if (onLocateDownload != null) {
            when (vm.openDownloaded(entry)) {
                ZyxfLocalOpenResult.OPENED -> {
                    vm.previewing = null
                    return
                }
                ZyxfLocalOpenResult.NO_VERIFIED_COPY -> {
                    // 同名同大小的旧文件由用户在下载管理中确认后打开。
                    locateDownload(entry)?.let { locate ->
                        locate()
                        return
                    }
                }
                ZyxfLocalOpenResult.FAILED -> Unit
            }
        }
        if (preview.canPreview(entry)) {
            vm.previewing = entry
            vm.previewFromSplit = isWide
        } else {
            vm.download(entry)
        }
    }

    // 目录内返回上一级；已在根目录时交给宿主。
    // 宽屏右栏的预览不算一层：返回不先关预览（和教师主页、日程的分屏同一个约定）。
    // 窄屏下预览是弹窗，它自己接返回。
    // 隐藏的 visited tab 仍留在组合里，返回键只该由当前可见的这一页接管
    BackHandler(enabled = visible && (stack.size > 1 || searching)) {
        when {
            searching -> vm.clearSearch()
            else -> vm.goTo(stack.lastIndex - 1)
        }
    }


    // 宽屏分栏里选的预览，转成窄屏后作废（见 previewFromSplit）。在组合里就判断、不渲染，
    // 所以不会先闪一下全屏再关掉；状态的清理放到 SideEffect 里，不在组合过程中写状态。
    val splitPreviewStale = !isWide && vm.previewFromSplit && vm.previewing != null
    if (splitPreviewStale) SideEffect { vm.previewing = null; vm.previewFromSplit = false }

    // 窄屏的预览是接近全高的底部弹窗（盖住底部 Tab 栏），一直留在组合里、按有没有选中文件开合。
    // 宽屏不走这一支：预览已经长在右栏里。
    preview.Sheet(
        file = if (!isWide && !splitPreviewStale) vm.previewing else null,
        onDismiss = { vm.previewing = null },
        onDownload = vm::download,
        downloadState = vm::stateFor,
        locateDownload = ::locateDownload,
    )

    // 宽屏：左栏列表、右栏预览。窄屏下 TwoPane 只渲染列表，预览走上面那个底部弹窗。
    //
    // 搜索框、面包屑、排序条都放进列表里跟着滚，不钉在顶上：玻璃顶栏下面铺的是列表，
    // 钉住的头部要么被压在玻璃后面，要么自己占一截、让玻璃底下永远只是一条纯色。
    val listPane: @Composable () -> Unit = {
    Column(
        Modifier
            .fillMaxSize()
            .background(pageBackgroundColor),
    ) {
        val header: LazyListScope.(stack: List<Crumb>, searching: Boolean) -> Unit = { stack, searching ->
            // 学辅 tab 的搜索和排序在顶栏里；压栈页没有那条顶栏，放在列表头部
            if (!searchInTopBar) {
                item(key = "search", contentType = "header") {
                    searchField(
                        vm.query,
                        vm::updateQuery,
                        {
                            vm.runSearch()
                            focus.clearFocus(force = true)
                            keyboard?.hide()
                        },
                    )
                }
            }
            if (!searchInTopBar && !searching) {
                item(key = "sort", contentType = "header") {
                    SortChipTab(
                        sort = vm.sort,
                        desc = vm.desc,
                        onPick = vm::pickSort,
                    )
                }
            }
            // 面包屑放在排序胶囊下面：先选维度，再看「我在哪、能退到哪」
            if (!searching && stack.size > 1) {
                item(key = "crumb", contentType = "header") {
                    Box(Modifier.enterOnce(1)) { Breadcrumb(stack = stack, onJump = vm::goTo) }
                }
            }
            if (searching) {
                item(key = "searchInfo", contentType = "header") {
                    Text(
                        if (vm.truncated) "检索结果（较多，已截断；关键词更具体能看到更多）"
                        else "检索结果 · ${entries.size} 条",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
            }
        }

        AppPullToRefresh(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                vm.reload()
            },
            scrollBehavior = scrollBehavior,
            // 下拉指示器从玻璃顶栏下面出来，不藏到玻璃后面
            topPadding = contentTopPadding,
            modifier = Modifier.fillMaxSize(),
        ) {
          // 每一级目录是一页：点进文件夹是标准推入（新的一层从右侧滑入、上一层让出变暗），退回反过来；
          // 跨级跳（点面包屑）按层级深浅定方向。和 App 子页面的推入同一套节奏
            com.xjtu.toolbox.ui.components.AppDrillContent(
                targetState = stack.toList(),
                depthOf = { it.size },
                contentKey = { it.lastOrNull()?.id },
                modifier = Modifier.fillMaxSize(),
                label = "zyxfFolder",
            ) { path ->
                val pageId = path.lastOrNull()?.id ?: 0
                // 只有当前这一级读实时状态（加载、出错、检索）；正在退场的那一页画它记着的内容
                val current = pageId == stack.lastOrNull()?.id
                val entries = if (current) entries else vm.listingOf(pageId).orEmpty()
                val searching = current && searching
                val loading = current && vm.loading
                val error = if (current) vm.error else null
                val saved = remember { folderScroll[pageId] }
                val listState = rememberLazyListState(saved?.first ?: 0, saved?.second ?: 0)
                if (current) com.xjtu.toolbox.ui.glass.ReportScrollPosition(listState)
                DisposableEffect(listState) {
                    onDispose { folderScroll[pageId] = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
                }
                val enterSignal = if (folderNavigated[0]) com.xjtu.toolbox.ui.components.PageSignal.False
                    else com.xjtu.toolbox.ui.components.LocalEnterAnimations.current
                CompositionLocalProvider(com.xjtu.toolbox.ui.components.LocalEnterAnimations provides enterSignal) {
                Box(Modifier.fillMaxSize().background(pageBackgroundColor)) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                scrollBehavior?.let {
                                    Modifier.nestedScroll(it.nestedScrollConnection)
                                } ?: Modifier
                            )
                            .overScrollVertical(),
                        // 底部留白必须走列表的 contentPadding，不能垫在外层 Column 上：
                        // 外层是「先铺底色、再 padding」，垫上去等于在悬浮底栏下面留了一整条
                        // 死的纯色带（底栏高 + 导航条，实测 80dp 上下），看着就是「底部一条很宽的状态栏」。
                        // 放进 contentPadding 则是列表能滚过去、玻璃底栏下面透出的是真内容。
                        contentPadding = PaddingValues(
                            top = contentTopPadding,
                            bottom = 16.dp + contentPadding.calculateBottomPadding(),
                        ),
                    ) {
                        header(path, searching)
                        // 加载、出错、空目录也是列表里的一项：头部照样在，能改搜索词、能点面包屑回上一级
                        val stateText = when {
                            loading && entries.isEmpty() -> null
                            error != null -> error
                            entries.isEmpty() -> if (searching) "没有匹配的资料" else "这个目录是空的"
                            else -> ""
                        }
                        if (stateText != "") {
                            item(key = "state", contentType = "state") {
                                Box(
                                    Modifier
                                        .fillParentMaxWidth()
                                        .fillParentMaxHeight(0.6f),
                                    Alignment.Center,
                                ) {
                                    if (stateText == null) {
                                        com.xjtu.toolbox.ui.components.LoadingState(message = null)
                                    } else {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(
                                                when {
                                                    error != null -> Icons.Default.CloudOff
                                                    searching -> Icons.Default.SearchOff
                                                    else -> Icons.Default.FolderOpen
                                                },
                                                contentDescription = null,
                                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
                                                modifier = Modifier.size(40.dp),
                                            )
                                            Spacer(Modifier.height(10.dp))
                                            Text(
                                                stateText,
                                                style = MiuixTheme.textStyles.body2,
                                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            // 文件夹、文件各收进一张卡：卡片视图是卡里两列的格子，列表视图是卡里一行一个，
                            // 格子之间都是细分隔线。以前每个文件夹一张独立白卡，几十张铺开很碎
                            val folders = entries.filter { it.isFolder }
                            val files = entries.filterNot { it.isFolder }
                            val onEntryClick: (ZyxfApi.Entry) -> Unit = ::openEntry
                            val listView = vm.listView
                            // 视图切换（#199）挂在第一个分区标题右边
                            val viewToggle: @Composable () -> Unit = { ViewToggle(listView, vm::toggleView) }
                            if (folders.isNotEmpty()) {
                                item(key = "folderHead", contentType = "section") {
                                    Box(Modifier.enterOnce(2)) {
                                        SectionLabel(if (searching) "匹配的文件夹 · 点开查看内容" else "文件夹", folders.size, viewToggle)
                                    }
                                }
                                if (listView) {
                                    itemsIndexed(folders, key = { _, it -> "folder-${it.id}" }, contentType = { _, _ -> "folderLine" }) { i, folder ->
                                        Box(Modifier.enterOnce(3 + i)) {
                                            FolderLine(folder, i == 0, i == folders.lastIndex, { onEntryClick(folder) }, { menuEntry = folder })
                                        }
                                    }
                                } else {
                                    val rows = folders.chunked(2)
                                    itemsIndexed(rows, key = { _, it -> "folders-${it.first().id}" }, contentType = { _, _ -> "folderRow" }) { i, pair ->
                                        GridRow(first = i == 0, last = i == rows.lastIndex, count = pair.size, modifier = Modifier.enterOnce(3 + i)) {
                                            pair.forEach { folder ->
                                                FolderTile(folder, Modifier.weight(1f), onLongClick = { menuEntry = folder }) { onEntryClick(folder) }
                                            }
                                        }
                                    }
                                }
                            }
                            if (files.isNotEmpty()) {
                                item(key = "fileHead", contentType = "section") {
                                    Box(Modifier.enterOnce(3)) {
                                        if (searching && folders.isNotEmpty()) Spacer(Modifier.height(20.dp))
                                        SectionLabel(
                                            if (searching) "独立匹配的文件 · 来源见下方路径" else "文件",
                                            files.size,
                                            if (folders.isEmpty()) viewToggle else null,
                                        )
                                    }
                                }
                                if (listView) {
                                    itemsIndexed(files, key = { _, it -> "file-${it.id}" }, contentType = { _, _ -> "fileLine" }) { i, entry ->
                                        Box(Modifier.enterOnce(4 + i)) {
                                            FileLine(
                                                entry = entry,
                                                state = vm.stateFor(entry),
                                                first = i == 0,
                                                last = i == files.lastIndex,
                                                onClick = { onEntryClick(entry) },
                                                onLongClick = { menuEntry = entry },
                                                onDownload = { vm.download(entry) },
                                                onLocateDownload = locateDownload(entry),
                                            )
                                        }
                                    }
                                } else {
                                    // 卡片视图是真格子：卡里两列，类型、名字、大小时间竖着排
                                    val rows = files.chunked(2)
                                    itemsIndexed(rows, key = { _, it -> "files-${it.first().id}" }, contentType = { _, _ -> "fileRow" }) { i, pair ->
                                        GridRow(first = i == 0, last = i == rows.lastIndex, count = pair.size, modifier = Modifier.enterOnce(4 + i)) {
                                            pair.forEach { entry ->
                                                FileTile(
                                                    entry = entry,
                                                    state = vm.stateFor(entry),
                                                    modifier = Modifier.weight(1f),
                                                    onClick = { onEntryClick(entry) },
                                                    onLongClick = { menuEntry = entry },
                                                    onDownload = { vm.download(entry) },
                                                    onLocateDownload = locateDownload(entry),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }
    }

    com.xjtu.toolbox.ui.adaptive.TwoPane(
        list = listPane,
        detail = {
          // 右栏的预览不跟着列表滚，整栏让出顶栏高度
          Box(Modifier.fillMaxSize().padding(top = contentTopPadding)) {
            val file = vm.previewing
            if (file != null) {
                // 实际预览保留独立底色，空栏才显示共享背景。
                Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
                    preview.Pane(
                        file = file,
                        onBack = { vm.previewing = null },
                        onDownload = { vm.download(file) },
                        downloadState = vm.stateFor(file),
                        onLocateDownload = locateDownload(file),
                    )
                }
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(pageBackgroundColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "选择一个文件预览",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
          }
        },
        listWidth = 380.dp,
    )

    ZyxfEntrySheet(
        entry = menuEntry,
        downloadState = menuEntry?.let(vm::stateFor),
        location = vm.location(),
        onTodo = {
            menuEntry?.let { e ->
                val ok = vm.addTodo(e)
                showBriefMessage(if (ok) "已加入待办" else "没加上")
            }
            menuEntry = null
        },
        onDownload = { menuEntry?.let(vm::download); menuEntry = null },
        onLocateDownload = menuEntry?.let(::locateDownload)?.let { locate ->
            { menuEntry = null; locate() }
        },
        onShare = if (vm.canShare) {
            { menuEntry?.let(vm::share); menuEntry = null }
        } else null,
        onAsk = { menuEntry?.let(vm::askPidai); menuEntry = null },
        onDismiss = { menuEntry = null },
    )
}

/** 文件夹卡片长成整页 / 缩回卡片多久（毫秒）。 */
private const val FOLDER_MORPH_MS = 420

/** 卡片 ↔ 整页的边框走一条先快后慢、不回弹的曲线。 */
@OptIn(ExperimentalSharedTransitionApi::class)


/** 卡片 / 列表视图切换（#199）。 */
@Composable
private fun ViewToggle(listView: Boolean, onToggle: () -> Unit) {
    Text(
        if (listView) "卡片视图" else "列表视图",
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.primary,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggle).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}



/** 「我在哪、能退到哪」：一整条路径胶囊（见 [com.xjtu.toolbox.ui.components.PathCapsule]）。 */
@Composable
private fun Breadcrumb(stack: List<Crumb>, onJump: (Int) -> Unit) {
    com.xjtu.toolbox.ui.components.PathCapsule(
        segments = stack.map { it.name },
        onJump = onJump,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
    )
}

/**
 * 默认的搜索框（桌面、Web 用）：页面级搜索统一用 [com.xjtu.toolbox.ui.components.AppSearchBar]，自带胶囊底色；
 * 手机的 COUI 搜索胶囊从宿主传进来，见 [ZyxfBrowseScreen] 的 `searchField`。
 */
@Composable
fun ZyxfSearchField(query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit) {
    com.xjtu.toolbox.ui.components.AppSearchBar(
        query = query,
        onQueryChange = onQueryChange,
        label = "搜课件、历年卷、笔记…",
        onSearch = { onSearch() },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/**
 * 排序顺序：COUI 分类胶囊行（`AppChipTabRow` → COUI `ChipTabRow`）。
 *
 * 字段与服务端 `SORT_FIELDS` 对齐（默认/名称/时间/大小）。和服务端/网页版一致：
 * 点当前项翻升/降序、点别的项换字段。原版分类栏点已选中项不回调，这里打开 `reselectable`
 * 让二次点击翻方向；「默认」本身没有方向，再点由 ViewModel 直接 no-op。
 * 时间默认降序——找资料时想看的是"最近传了什么"，而不是三年前的第一份。
 *
 * 用 `ChipTabRow` 而不是自己铺一排 `ChipTab`：二次点击和横滑滚动它都自带，而且胶囊的浮层投影
 * 由整栏共享一层、向下留了 100dp 余量；自己塞进 `horizontalScroll` 的话，投影会在滚动容器的
 * 下沿被硬裁掉，看起来就是胶囊下面一条深灰 / 浅灰的分界线。顶栏里采顶栏那层模糊，
 * 列表里由它自己垫一条实色底。
 */
@Composable
private fun SortChipTab(
    sort: ZyxfApi.Sort,
    desc: Boolean,
    onPick: (ZyxfApi.Sort) -> Unit,
) {
    val arrow = when {
        sort == ZyxfApi.Sort.MANUAL -> ""
        desc -> " ↓"
        else -> " ↑"
    }
    AppChipTabRow(
        options = ZyxfApi.Sort.entries,
        selected = sort,
        onSelect = onPick,
        label = { option -> if (option == sort) option.label + arrow else option.label },
        reselectable = true,
    )
}

/**
 * 学辅 tab 顶栏里的排序胶囊：和搜索框在同一个 COUI 顶栏表面里，
 * 上滑后大标题收起，搜索 + 排序一起悬浮在页面顶部。
 *
 * 排序字段/方向由宿主从 ViewModel 读出来后传进来，宿主那一层也跟着重组，
 * 避免顶栏子组合拿到旧的选中态。
 */
@Composable
fun ZyxfTopBarSortChips(
    sort: ZyxfApi.Sort,
    desc: Boolean,
    onPick: (ZyxfApi.Sort) -> Unit,
) {
    SortChipTab(sort = sort, desc = desc, onPick = onPick)
}

/**
 * 文件类型色标。
 *
 * 用带颜色的扩展名方块而不是给每种类型画一个图标：资料站上就那么几类
 * （pdf / ppt / doc / xls / 压缩包），颜色已经足够一眼分辨，
 * 而引二十个图标既臃肿又和 MIUIX 的线性图标风格打架。
 */
internal fun extTone(ext: String): Pair<Long, String> {
    val e = ext.lowercase().removePrefix(".")
    return when (e) {
        "pdf" -> 0xFFE5484D to "PDF"
        "doc", "docx", "wps", "rtf", "dot", "dotx", "wpt" -> 0xFF3B82F6 to "DOC"
        "ppt", "pptx", "pps", "ppsx", "potx", "dpt", "dps" -> 0xFFF0A23C to "PPT"
        "xls", "xlsx", "xlt", "xltx", "et", "csv" -> 0xFF3FBF7F to "XLS"
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2" -> 0xFF9BA1A6 to "ZIP"
        "txt", "md" -> 0xFF6B7280 to "TXT"
        else -> 0xFF8B5CF6 to (e.take(3).uppercase().ifBlank { "?" })
    }
}

@Composable
private fun SectionLabel(title: String, count: Int, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 22.dp, end = 14.dp, top = 12.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "$count",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.7f),
        )
        if (trailing != null) {
            Spacer(Modifier.weight(1f))
            trailing()
        }
    }
}

/** 文件夹配色：按名字取，同一个目录每次颜色一样；八种都是中等饱和度，深浅色下都不刺眼。 */
private val FOLDER_TONES = longArrayOf(
    0xFF3B82F6, 0xFF14B8A6, 0xFFF0A23C, 0xFF8B5CF6, 0xFFEC4899, 0xFF3FBF7F, 0xFFE5484D, 0xFF0EA5E9,
)

internal fun folderTone(name: String) =
    androidx.compose.ui.graphics.Color(FOLDER_TONES[(name.hashCode() and 0x7fffffff) % FOLDER_TONES.size])

/** 取名字里第一个能当「首字」的字符，跳过开头的括号和空格。 */
private fun folderInitial(name: String): String =
    name.trim().trimStart('(', '（', '[', '【', '《', '「').firstOrNull()?.toString() ?: "?"

/**
 * 文件夹：课程首字 + 按名字取色的小卡片，两列排开，一屏能看到的目录多一倍。
 * 以前统一一个蓝色文件夹图标，根目录一屏全是同一种颜色，只能靠读字找课。
 */
@Composable
private fun FolderTile(entry: ZyxfApi.Entry, modifier: Modifier, onLongClick: () -> Unit, onClick: () -> Unit) {
    val tone = folderTone(entry.name)
    Row(
        modifier
            .background(com.xjtu.toolbox.ui.components.AppCardColor)
            .entryClicks(onClick, onLongClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(tone.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                folderInitial(entry.name),
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Bold,
                color = tone,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            entry.name,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 分组卡里的一行格子：首行圆上角、末行圆下角，格子之间竖分隔线，行与行之间横分隔线，
 * 连起来是一整张卡。只有一个格子的行在右边留空位，不把它拉宽。
 */
@Composable
private fun GridRow(first: Boolean, last: Boolean, count: Int, modifier: Modifier = Modifier, cells: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val r = 18.dp
    val shape = RoundedCornerShape(
        topStart = if (first) r else 0.dp, topEnd = if (first) r else 0.dp,
        bottomStart = if (last) r else 0.dp, bottomEnd = if (last) r else 0.dp,
    )
    val line = MiuixTheme.colorScheme.dividerLine
    Column(
        modifier
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(com.xjtu.toolbox.ui.components.AppCardColor),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
                .drawBehind {
                    // 两格中间一道竖线，上下各留一点不顶到头
                    if (count < 2) return@drawBehind
                    val inset = 12.dp.toPx()
                    drawLine(line, Offset(size.width / 2, inset), Offset(size.width / 2, size.height - inset), 0.5.dp.toPx())
                },
        ) {
            cells()
            if (count < 2) Spacer(Modifier.weight(1f))
        }
        if (!last) {
            Box(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(0.5.dp).background(line))
        }
    }
}

/** 文件格子：类型方块和下载在上，名字（两行）在中，大小 · 时间（搜索时带路径）在下。 */
@Composable
private fun FileTile(
    entry: ZyxfApi.Entry,
    state: String?,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onLocateDownload: (() -> Unit)?,
) {
    Column(
        modifier
            .fillMaxHeight()
            .entryClicks(onClick, onLongClick)
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (tone, label) = extTone(entry.ext)
            val color = androidx.compose.ui.graphics.Color(tone)
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MiuixTheme.textStyles.footnote2, fontWeight = FontWeight.Black, color = color, maxLines = 1)
            }
            if (entry.isFresh) {
                Spacer(Modifier.width(6.dp))
                Text(
                    "新",
                    style = MiuixTheme.textStyles.footnote2,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            when {
                state == DOWNLOADING -> CircularProgressIndicator(size = 20.dp, strokeWidth = 2.dp, progress = null)
                onLocateDownload != null -> ZyxfLocateDownloadButton(onLocateDownload)
                state == ZYXF_DOWNLOADED -> Text(state, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.primary, maxLines = 1)
                else -> IconButton(onClick = onDownload, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.Download,
                        contentDescription = if (state == ZYXF_DOWNLOAD_FAILED) "下载失败，重试" else "下载",
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            entry.name,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val sub = listOfNotNull(
            entry.path.takeIf { it.isNotBlank() },
            entry.sizeText.takeIf { it.isNotBlank() },
            entry.timeText.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        if (sub.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(sub, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
