package com.xjtu.toolbox.jiaocai1


import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.tabContentPadding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.ui.components.AppDropdownMenu
import androidx.compose.foundation.layout.PaddingValues
import com.xjtu.toolbox.ui.components.AppDropdownMenu
import com.xjtu.toolbox.ui.components.MenuMorph
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.LoadingState
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.glass.toPaddingValues

private const val DEFAULT_ASPECT = 700f / 1050f

typealias Jiaocai1AskAgent = suspend (pageLabel: String, loadPage: suspend () -> ByteArray?) -> Unit

/**
 * 教材全文阅读器。
 *
 * 不用 WebView：原站水印是 reader.js 在图片加载后用 canvas 叠的，走 WebView 会把这段
 * 脚本一起跑了。这里按页取 JPEG 自己渲染，也便于做缓存和预取。
 *
 * 1. `site: SiteSession` → [Jiaocai1Source]（取数，含页字节与预取）；书架落盘 → [Jiaocai1ShelfStore]；
 * 2. `Jiaocai1PageLoader.load`（`Bitmap`）→ [Jiaocai1PageImages.load]（`ImageBitmap`）——
 *    解码走 `:core` 的图片缝，所以屏上画的是公共类型的位图（`Image(bitmap = …)` 不再需要
 *    `asImageBitmap()`）；
 * 3. `Jiaocai1Prefs` 与使用声明改成不用 `Context` 的版本（键值缝，同名文件同名键）；
 * 4. `LocalAppLoginState.handleAuthExpired` → `:shared:navigation` 的 [LocalAuthExpiry]（与其余屏同一条缝）。
 */
@Composable
fun Jiaocai1ReaderScreen(
    source: Jiaocai1Source,
    shelfStore: Jiaocai1ShelfStore,
    ssno: String,
    fallbackTitle: String = "",
    onBack: () -> Unit,
    onOpenPageTools: ((title: String, pageIndex: Int) -> Unit)? = null,
    annotationStore: Jiaocai1AnnotationStore? = null,
    penPalette: Jiaocai1PenPalette? = null,
    onAskAgent: Jiaocai1AskAgent? = null,
    askAgentLabel: String = "问小岱",
) {
    val authExpiry = LocalAuthExpiry.current
    val vm: Jiaocai1ReaderViewModel = viewModel(key = "jiaocai1-reader-$ssno") {
        Jiaocai1ReaderViewModel(source, shelfStore)
    }
    vm.bind(ssno, fallbackTitle)
    Jiaocai1UsageNotice(onDecline = onBack)

    vm.progressWarning?.let { warning ->
        LaunchedEffect(vm, warning) { com.xjtu.toolbox.platform.showBriefMessage(warning) }
    }

    if (vm.authExpired) {
        LaunchedEffect(ssno) {
            vm.authExpired = false
            authExpiry.onAuthExpired(AppRoute.Jiaocai1Reader(ssno, fallbackTitle),
                onBack,
            )
        }
    }

    val title = vm.handle?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle.ifBlank { "教材全文" }
    val images = vm.images

    when {
        vm.loading -> ReaderShell(title, onBack) { LoadingState("正在准备阅读…") }
        vm.error != null || vm.handle == null -> ReaderShell(title, onBack) {
            ErrorState(vm.error ?: "打开失败", onRetry = { vm.retry() })
        }
        else -> ReaderContent(
            vm = vm,
            handle = vm.handle!!,
            images = images,
            title = title,
            onBack = onBack,
            onOpenPageTools = onOpenPageTools,
            annotationStore = annotationStore,
            penPalette = penPalette,
            onAskAgent = onAskAgent,
            askAgentLabel = askAgentLabel,
        )
    }
}

@Composable
private fun ReaderShell(title: String, onBack: () -> Unit, body: @Composable () -> Unit) {
    PageScaffold(
        title = title,
        onBack = onBack,
    ) { page ->
        Box(Modifier.fillMaxSize().padding(page.toPaddingValues()), contentAlignment = Alignment.Center) { body() }
    }
}

@Composable
private fun ReaderContent(
    vm: Jiaocai1ReaderViewModel,
    handle: Jiaocai1BookHandle,
    images: Jiaocai1PageImages,
    title: String,
    onBack: () -> Unit,
    onOpenPageTools: ((String, Int) -> Unit)?,
    annotationStore: Jiaocai1AnnotationStore?,
    penPalette: Jiaocai1PenPalette?,
    onAskAgent: Jiaocai1AskAgent?,
    askAgentLabel: String,
) {
    val scope = rememberCoroutineScope()
    val pages = handle.pages

    var vertical by remember { mutableStateOf(Jiaocai1Prefs.verticalScroll()) }
    var chromeVisible by remember { mutableStateOf(true) }
    var showToc by remember { mutableStateOf(false) }
    var showPenTools by remember { mutableStateOf(false) }
    var preparingPage by remember(handle.ssno) { mutableStateOf(false) }
    val pen = remember(handle.ssno, annotationStore, penPalette, scope) {
        TextbookPenControls(penPalette, annotationStore, scope)
    }
    var aspect by remember(handle.ssno) { mutableFloatStateOf(DEFAULT_ASPECT) }
    var currentScale by remember { mutableFloatStateOf(1f) }
    var sliderValue by remember { mutableFloatStateOf(vm.pageIndex.toFloat()) }

    val pagerState = rememberPagerState(
        initialPage = vm.pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
        pageCount = { pages.size },
    )
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = vm.pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
    )

    // 左右翻页和上下滚动各记各的位置。切方向时先把新容器挪到当前页，再开始往回报页码：
    // 否则新容器第一次上报的是它自己停在的旧页，把阅读进度改回去，随后的同步也以为已经一致（#1009）
    LaunchedEffect(pagerState, vertical) {
        if (vertical) return@LaunchedEffect
        if (vm.pageIndex in pages.indices && pagerState.currentPage != vm.pageIndex) {
            pagerState.scrollToPage(vm.pageIndex)
        }
        snapshotFlow { pagerState.currentPage }.collect { vm.setPage(it) }
    }
    LaunchedEffect(listState, vertical) {
        if (!vertical) return@LaunchedEffect
        if (vm.pageIndex in pages.indices && listState.firstVisibleItemIndex != vm.pageIndex) {
            listState.scrollToItem(vm.pageIndex)
        }
        snapshotFlow { listState.firstVisibleItemIndex }.collect { vm.setPage(it) }
    }
    LaunchedEffect(vm.pageIndex, vertical) {
        sliderValue = vm.pageIndex.toFloat()
        if (!vertical && pagerState.currentPage != vm.pageIndex) {
            pagerState.scrollToPage(vm.pageIndex)
        }
        if (vertical && listState.firstVisibleItemIndex != vm.pageIndex) {
            listState.scrollToItem(vm.pageIndex)
        }
    }

    fun jumpTo(index: Int) {
        vm.setPage(index)
        scope.launch {
            if (vertical) listState.scrollToItem(index)
            else pagerState.scrollToPage(index)
        }
    }

    com.xjtu.toolbox.ui.input.HorizontalArrowKeys(enabled = !vertical) { step ->
        val target = vm.pageIndex + step
        (target in pages.indices).also { if (it) jumpTo(target) }
    }

    // 上下滚动时书页从顶栏下面滚过去；左右翻页时每页让出顶栏高度。点书页收起顶栏和底部进度条
    PageScaffold(
        title = title,
        onBack = onBack,
        showTopBar = chromeVisible,
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    com.xjtu.toolbox.ui.glass.CouiIconMenu(
                        expanded = showToc,
                        onExpandedChange = { showToc = it },
                        icon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = "目录") },
                    ) {
                        // COUI 菜单项没有 trailing 槽：页码并进标题（「章节 · 第 N 页」）
                        Jiaocai1Paging.sectionStarts(pages).forEach { (typeIndex, start) ->
                            option("${Jiaocai1Paging.TYPE_NAMES[typeIndex]} · 第 ${start + 1} 页") {
                                jumpTo(start)
                            }
                        }
                    }
                }
                if (annotationStore != null) {
                    Box {
                        com.xjtu.toolbox.ui.glass.CouiIconMenu(
                            expanded = showPenTools,
                            onExpandedChange = { showPenTools = it },
                            icon = {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = pen.tool?.let { "触控笔 · ${it.label}" } ?: "触控笔批注",
                                    tint = if (pen.tool == null) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.primary,
                                )
                            },
                        ) {
                            TextbookPenTool.entries.forEach { candidate ->
                                val label = if (candidate == TextbookPenTool.Highlight && penPalette == null) "矩形高亮"
                                    else candidate.label
                                option(label, selected = pen.tool == candidate) {
                                    pen.tool = candidate
                                }
                            }
                            if (pen.tool != null) option("退出批注模式") { pen.tool = null }
                        }
                    }
                }
                if (onAskAgent != null && pages.isNotEmpty()) {
                    CouiToolbarActionButton(
                        enabled = !preparingPage,
                        onClick = {
                            val index = if (vertical) listState.firstVisibleItemIndex else pagerState.currentPage
                            val page = pages.getOrNull(index) ?: return@CouiToolbarActionButton
                            preparingPage = true
                            scope.launch {
                                try {
                                    onAskAgent(page.label) { vm.pageBytes(handle, page) }
                                } catch (failure: CancellationException) {
                                    throw failure
                                } catch (_: Exception) {
                                    com.xjtu.toolbox.platform.showBriefMessage("当前页图读取失败，请稍后重试")
                                } finally {
                                    preparingPage = false
                                }
                            }
                        },
                    ) {
                        Icon(Icons.Default.SmartToy, contentDescription = if (preparingPage) "正在准备页图" else askAgentLabel)
                    }
                }
                if (onOpenPageTools != null && vm.pageIndex in pages.indices) {
                    CouiToolbarActionButton(onClick = { onOpenPageTools(title, vm.pageIndex) }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "教材助手")
                    }
                }
                CouiToolbarActionButton(
                    onClick = {
                        vertical = !vertical
                        Jiaocai1Prefs.setVerticalScroll(vertical)
                    }
                ) {
                    Icon(
                        if (vertical) Icons.Default.SwapHoriz else Icons.Default.SwapVert,
                        contentDescription = if (vertical) "改为左右翻页" else "改为上下滚动",
                    )
                }
            }
        },
    ) { chrome ->
        val showAnnotationBar = chromeVisible && penPalette != null && pen.tool != null
        val glassTop = chrome.top + if (showAnnotationBar) 48.dp else 0.dp
        Box(
            Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.surfaceVariant)
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val targetPx = with(LocalDensity.current) { maxWidth.toPx().toInt() }
                if (vertical) {
                    // 顶栏起雾按列表真实位置（钉住的顶栏由骨架那份 behavior 接）
                    com.xjtu.toolbox.ui.glass.ReportScrollPosition(listState)
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = tabContentPadding(PaddingValues(top = glassTop)),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(pages, key = { _, p -> p.fileName }) { index, page ->
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(aspect.takeIf { it > 0f } ?: DEFAULT_ASPECT)
                            ) {
                                PageSlot(
                                    handle = handle,
                                    page = page,
                                    images = images,
                                    targetWidthPx = targetPx,
                                    aspect = aspect,
                                    vm = vm,
                                    isCurrent = index == vm.pageIndex,
                                    currentScale = if (index == vm.pageIndex) currentScale else 1f,
                                    annotationStore = annotationStore,
                                    pen = pen,
                                    passHorizontalAtEdge = false,
                                    passVerticalAtEdge = true,
                                    onAspectResolved = { if (page.index == 0 || aspect == DEFAULT_ASPECT) aspect = it },
                                    onTap = { chromeVisible = !chromeVisible },
                                    onScaleChange = { if (index == vm.pageIndex) currentScale = it },
                                )
                            }
                        }
                    }
                } else {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = glassTop),
                        beyondViewportPageCount = 1,
                    ) { index ->
                        val page = pages[index]
                        PageSlot(
                            handle = handle,
                            page = page,
                            images = images,
                            targetWidthPx = targetPx,
                            aspect = aspect,
                            vm = vm,
                            isCurrent = index == vm.pageIndex,
                            currentScale = if (index == vm.pageIndex) currentScale else 1f,
                            annotationStore = annotationStore,
                            pen = pen,
                            passHorizontalAtEdge = true,
                            passVerticalAtEdge = false,
                            onAspectResolved = { if (page.index == 0 || aspect == DEFAULT_ASPECT) aspect = it },
                            onTap = { chromeVisible = !chromeVisible },
                            onScaleChange = { if (index == pagerState.currentPage) currentScale = it },
                        )
                    }
                }
            }

            if (showAnnotationBar) {
                TextbookAnnotationBar(pen, Modifier.align(Alignment.TopCenter).padding(top = chrome.top))
            }

            if (chromeVisible && pages.isNotEmpty()) {
                val previewIndex = sliderValue.toInt().coerceIn(0, pages.lastIndex)
                val previewPage = pages[previewIndex]
                ReaderBottomBar(
                    label = previewPage.label,
                    position = "${previewIndex + 1} / ${pages.size}",
                    pageValue = sliderValue,
                    pageCount = pages.size,
                    onPageChange = { sliderValue = it },
                    onPageChangeFinished = { jumpTo(sliderValue.toInt().coerceIn(0, pages.lastIndex)) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
                )
            }
        }
    }

}

@Composable
private fun TextbookAnnotationBar(
    pen: TextbookPenControls,
    modifier: Modifier,
) {
    val colors = when (pen.tool) {
        TextbookPenTool.Ink -> pen.palette?.ink.orEmpty()
        TextbookPenTool.Highlight -> pen.palette?.highlighter.orEmpty()
        else -> emptyList()
    }
    val selected = if (pen.tool == TextbookPenTool.Ink) pen.ink else pen.highlighter
    val editor = pen.activeEditor
    val pageLabel = pen.activePage?.second
    Row(
        modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface).height(48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            colors.forEach { color ->
                val active = color == selected
                Box(
                    Modifier.size(44.dp).selectable(active, role = Role.RadioButton) {
                        if (pen.tool == TextbookPenTool.Ink) pen.ink = color else pen.highlighter = color
                    }.semantics { contentDescription = color.label },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(24.dp).background(Color(color.argb), CircleShape)
                            .border(1.dp, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.3f), CircleShape),
                    )
                    if (active) {
                        Box(Modifier.size(32.dp).border(2.dp, MiuixTheme.colorScheme.onSurface, CircleShape))
                    }
                }
            }
        }
        val tool = pen.tool
        val width = pen.widthFor(tool)
        val widths = pen.widthsFor(tool)
        if (width != null && widths != null) {
            Box {
                var widthMenu by remember(tool) { mutableStateOf(false) }
                TextButton(
                    "笔宽",
                    { widthMenu = true },
                    modifier = Modifier.semantics { stateDescription = "${width.roundToInt()}%" },
                )
                AppDropdownMenu(
                    expanded = widthMenu,
                    onDismissRequest = { widthMenu = false },
                    morph = MenuMorph.FromRow,
                ) {
                    Column(
                        Modifier.widthIn(min = 200.dp, max = 250.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("笔宽 ${width.roundToInt()}%")
                        val kind = if (tool == TextbookPenTool.Ink) Jiaocai1AnnotationKind.Ink
                            else Jiaocai1AnnotationKind.Highlighter
                        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                            val previewWidth = 480.dp.toPx() * kind.strokeWidthFraction(width)
                            drawLine(
                                color = selected?.let { Color(it.argb) } ?: Color.Black,
                                start = Offset(size.width * 0.2f, size.height / 2),
                                end = Offset(size.width * 0.8f, size.height / 2),
                                strokeWidth = previewWidth,
                                cap = StrokeCap.Round,
                            )
                        }
                        Slider(
                            value = width,
                            onValueChange = {
                                if (tool == TextbookPenTool.Ink) pen.inkWidth = it else pen.highlighterWidth = it
                            },
                            valueRange = widths.minPercent.toFloat()..widths.maxPercent.toFloat(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        if (pageLabel != null) {
            Text(
                editor?.error?.let { "$pageLabel · $it" } ?: pageLabel,
                modifier = Modifier.widthIn(max = 76.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (editor?.error == null) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.error,
            )
        }
        TextButton("撤销", { editor?.undo() }, enabled = editor?.canUndo == true)
        TextButton("重做", { editor?.redo() }, enabled = editor?.canRedo == true)
    }
}

@Composable
private fun PageSlot(
    handle: Jiaocai1BookHandle,
    page: Jiaocai1Page,
    images: Jiaocai1PageImages,
    targetWidthPx: Int,
    aspect: Float,
    vm: Jiaocai1ReaderViewModel,
    isCurrent: Boolean,
    currentScale: Float,
    annotationStore: Jiaocai1AnnotationStore?,
    pen: TextbookPenControls,
    passHorizontalAtEdge: Boolean,
    passVerticalAtEdge: Boolean,
    onAspectResolved: (Float) -> Unit,
    onTap: () -> Unit,
    onScaleChange: (Float) -> Unit,
) {
    Jiaocai1ZoomablePage(
        aspect = aspect,
        passHorizontalAtEdge = passHorizontalAtEdge,
        passVerticalAtEdge = passVerticalAtEdge,
        onTap = onTap,
        onScaleChange = onScaleChange,
    ) {
        PageImage(
            handle = handle,
            page = page,
            images = images,
            targetWidthPx = targetWidthPx,
            tier = if (isCurrent && currentScale > 1.5f) Jiaocai1DecodeTier.DETAIL else Jiaocai1DecodeTier.SCREEN,
            onAspectResolved = onAspectResolved,
            onReopen = vm::reopenFresh,
            annotationStore = annotationStore,
            pen = pen,
        )
    }
}

@Composable
private fun PageImage(
    handle: Jiaocai1BookHandle,
    page: Jiaocai1Page,
    images: Jiaocai1PageImages,
    targetWidthPx: Int,
    tier: Jiaocai1DecodeTier,
    onAspectResolved: (Float) -> Unit,
    /** 丢掉这本书的缓存整本重开：单页重试连着失败几次才给这一招。 */
    onReopen: () -> Unit,
    annotationStore: Jiaocai1AnnotationStore?,
    pen: TextbookPenControls,
) {
    var bitmap by remember(page.fileName) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(page.fileName) { mutableStateOf(false) }
    // 点「重试」只重取这一页；连着失败到第二次才露出「清缓存重新打开」
    var attempt by remember(page.fileName) { mutableIntStateOf(0) }

    LaunchedEffect(page.fileName, targetWidthPx, tier, attempt) {
        if (targetWidthPx <= 0) return@LaunchedEffect
        val raw = images.load(handle, page, targetWidthPx, tier)
        if (raw == null) {
            if (bitmap == null) failed = true
            return@LaunchedEffect
        }
        failed = false
        bitmap = raw
        if (raw.height > 0) onAspectResolved(raw.width.toFloat() / raw.height)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        when {
            bmp != null && annotationStore != null -> AnnotatedTextbookPage(bmp, page.label, page.fileName, pen)
            bmp != null -> Image(
                bitmap = bmp,
                contentDescription = page.label,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "${page.label} 加载失败",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    com.xjtu.toolbox.ui.components.TextLink(text = "重试", onClick = { failed = false; attempt++ })
                    if (attempt >= REOPEN_AFTER_FAILURES) {
                        com.xjtu.toolbox.ui.components.TextLink(text = "清缓存重新打开", onClick = onReopen)
                    }
                }
            }
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(8.dp))
                Text(
                    page.label,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun ReaderBottomBar(
    label: String,
    position: String,
    pageValue: Float,
    pageCount: Int,
    onPageChange: (Float) -> Unit,
    onPageChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(MiuixTheme.colorScheme.background.copy(alpha = 0.94f))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    position,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        if (pageCount > 1) {
            Spacer(Modifier.height(6.dp))
            Slider(
                value = pageValue.coerceIn(0f, (pageCount - 1).toFloat()),
                onValueChange = onPageChange,
                onValueChangeFinished = onPageChangeFinished,
                valueRange = 0f..(pageCount - 1).toFloat(),
                steps = (pageCount - 2).coerceAtLeast(0),
                colors = SliderDefaults.sliderColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 同一页连着失败几次后才提供整本清缓存重开。 */
private const val REOPEN_AFTER_FAILURES = 2
