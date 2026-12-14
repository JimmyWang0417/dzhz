package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.components.LocalWallpaperGlass
import com.xjtu.toolbox.ui.components.LiquidGlassBlur
import com.xjtu.toolbox.tips.HomeTipRow
import com.xjtu.toolbox.tips.TipsStore
import com.xjtu.toolbox.bulletin.BulletinLevel
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.HeroRowInk
import com.xjtu.toolbox.ui.components.rememberWallpaperCover
import com.xjtu.toolbox.ui.components.WallpaperGlassBlur
import com.xjtu.toolbox.ui.components.rememberWallpaperGlass
import com.xjtu.toolbox.ui.components.LocalSystemWallpaperAvailable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.IntState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshots.SnapshotStateSet
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.xjtu.toolbox.bulletin.BulletinNoticePanel
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.settings.SettingsStore
// 两个同名 revision：一个是本页布局自己的（com.xjtu.toolbox.home），一个是全应用设置那套
// （com.xjtu.toolbox.settings）。背景 / 材质 / 顶栏排法与经典版共用后者，故起别名区分。
import com.xjtu.toolbox.settings.HomeLayoutRevision as SettingsRevision
import com.xjtu.toolbox.ui.components.GapNote
import com.xjtu.toolbox.ui.components.HeroCustomBackground
import com.xjtu.toolbox.ui.components.WallpaperGlass
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.components.rememberLiquidMood
import com.xjtu.toolbox.ui.glass.rememberCouiPageBackdrop
import com.xjtu.toolbox.ui.theme.EditorialRule
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback
import top.yukonga.miuix.kmp.utils.overScrollVertical
import com.xjtu.toolbox.ui.overlay.MorphDialog

/**
 * 首页「卡片组」布局——**dev 那套「小组件」就是这一套的前身**，两者已合成一份。
 *
 * 版面从「刊头 + 头卡 + 一堆分类卡」改成「刊头 + 头卡 + **可编辑的卡片组**」：
 * 每组是一片组件网格，组件的大小、位置、所属组都能在编辑态里拖。
 * 「常用功能」不再是特权区，它就是第一组。
 *
 * 合并时从小组件那套搬过来的能力：材质四态里的纯色 / 渐变薄底、
 * 一镜到底接线（`HomeTileBoard` 的 `tileOpen`、本文件的 `rowOf` 里 `onSeamlessClick`）、
 * 付款码大卡的二维码（`HomeTileBoard` 的 `PaymentCodeOverlay`）。
 * 只剩「经典分类卡」作为回落，见 [HomeClassicScreen]；入口分派在 [HomeScreen]。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeCardGroupScreen(
    host: HomeHost,
    modifier: Modifier = Modifier,
    scrollBehavior: CouiTopBarScrollBehavior? = null,
    /** 悬浮底栏的总占位高度：底栏浮在内容之上，页面末尾得自己留出来。 */
    extraBottomPadding: Dp = 0.dp,
    /** 页面顶边到内容的留白（状态栏，玻璃风格下还有壳的顶栏）：顶栏和模糊带从屏幕顶边画起。 */
    contentTopPadding: Dp = 0.dp,
    /** 壳把整页上移的量（见 `ShellPageInsets.contentTopShift`）；顶栏遮罩按它补回屏幕顶边。 */
    contentTopShift: () -> Dp = { 0.dp },
    /** 顶栏右上角那一排圆钮（`:app` 是搜索、通知）。null = 这一端没有顶栏。 */
    topActions: (@Composable () -> Unit)? = null,
    /** 顶栏中段的可展开搜索（`:app` 是 COUI 搜索组件）；null = 没有。 */
    topBarSearch: (@Composable () -> Unit)? = null,
    /** 搜索展开态与搜索结果内容层（`:app` 提供）；null = 没有。 */
    searching: Boolean = false,
    searchContent: (@Composable (topPadding: Dp) -> Unit)? = null,
    /** 两套首页共用的滚动位置（见 HomeScreen）：切换布局时不跳回顶部。 */
    scrollState: ScrollState = rememberScrollState(),
) {
    val honored = host.honoredCards
    // 用目录全量：图标配色按它在目录里的下标取，过滤会让配色挪位。
    val catalog = remember(host.audience, host.extraServices) {
        AppServices.homeFor(host.audience) + host.extraServices
    }

    // ── 布局与主页设置 ──
    val layoutStore = remember { HomeLayoutStore() }
    // 背景 / 卡片材质 / 顶栏排法这三组**与经典版、小组件共用同一份落盘**（`SettingsStore`）：
    // 三套布局切来切去时，壁纸和玻璃不该跟着变；布局本身（格位、分组）、网格开关、折射子开关、
    // 背景不透明度才是卡片组独有的，留在 `HomeLayoutStore` 里。
    val settings = remember { SettingsStore() }
    val settingsRevision = SettingsRevision.current
    val revision = HomeLayoutRevision.current
    val editing = remember { HomeEditState() }
    val stored = remember(revision, host.audience, host.quickRoutes, host.extraServices) {
        layoutStore.load(host.audience, host.quickRoutes, host.extraServices)
    }
    val shownRoutes = remember(catalog, host.openableRouteIds) {
        val openable = host.openableRouteIds
        catalog.mapTo(HashSet()) { it.route.id }.apply { if (openable != null) retainAll(openable) }
    }
    val draft = editing.draft
    // 目录里没有的块（旧版本存的、这个账号看不到的）不进布局：只是不画的话它照样占格，组里留一大片空白
    val layout = remember(draft, stored, shownRoutes) { (draft ?: stored).onlyRoutes(shownRoutes) }
    val grid = layoutStore.grid
    val look = rememberCardGroupLook(settings, layoutStore, settingsRevision, revision)
    // 只认第一次传进来的那个：看板、手势和顶栏都抓着它，中途换一个只会让它们各滚各的
    val scroll = remember { scrollState }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val motion = remember { EditMotion(editing.on) }
    // 预备态（捏合刚两指落下）里编辑态的界面已经组合好，但对外还不算进了编辑态
    val editShown = editing.on && !motion.armed

    val faces by rememberCardFaces(host, catalog, honored)

    val quickVisible = HomeCard.QUICK_ACTIONS in honored

    /** 组的可见性规则：渲染列表（预览）与几何表（数据）共用同一份，两边的组顺序才永远一致。 */
    fun groupVisible(group: HomeGroup): Boolean =
        HomeCard.SERVICE_GRID in honored &&
            (group.id != HomeLayoutDefaults.QUICK_GROUP || quickVisible) &&
            (editShown || group.tiles.any { faces.containsKey(it.routeId) })
    // 数据版布局的可见组：几何表与组排序的输入。拖拽中数据不变（预览不改数据），命中区间恒定
    val visibleGroups = layout.groups.filter(::groupVisible)

    val metrics = density.boardMetrics()
    val board = remember {
        CardGroupBoard(layoutStore, editing, motion, scroll, scope, layout, grid, visibleGroups, metrics, stored, shownRoutes, ::groupVisible)
    }
    board.sync(layout, grid, visibleGroups, metrics, stored, shownRoutes, ::groupVisible)
    val session = board.session
    val anchor = board.anchor

    EditModeGuards(editing = editShown, onExit = { board.saveAndQuitEdit() })
    // 页面整个被移出组合（宿主直接销毁这一页）：补一次落盘
    DisposableEffect(Unit) {
        onDispose { board.saveDraftOnDispose() }
    }

    // 有宿主给的按钮才有折叠顶栏（桌面、Web 的壳有自己的顶栏）
    val collapsible = topActions != null
    val masthead = HomeCard.GREETING in honored
    val barPx = with(density) { BAR_HEIGHT.toPx() }
    var mastheadPx by remember { mutableIntStateOf(0) }
    // 刊头先让出一栏高度、再画在顶栏下面，所以滑完整个刊头才算折叠完成
    val rangePx = if (masthead && mastheadPx > 0) mastheadPx.toFloat().coerceAtLeast(barPx) else barPx
    val progress = { (scroll.value / rangePx).coerceIn(0f, 1f) }

    val pageBackdrop = rememberCouiPageBackdrop()
    val staging = rememberGroupStaging(visibleGroups, editShown, scroll, density)
    val env = CardGroupEnv(host, honored, catalog, look, board, staging, faces, editShown, ::groupVisible)

    anchor.noteGroups(editShown, visibleGroups)
    LaunchedEffect(editShown) { anchor.animateSwitch(editShown, visibleGroups, metrics.headerPx) }
    // remember(editShown) 的 calculation 只在编辑态切换的那一次组合里跑，且早于布局
    remember(editShown) { anchor.planFix(editShown, visibleGroups, metrics) }
    SideEffect { anchor.applyFix() }

    // 「恢复默认分组和布局」：抽屉里确认之后立刻生效——**不退出编辑态**，但手上的草稿换成新的
    // 默认布局（抽屉自己已经关了，见 HomeSettingsBody）。只看 reset 这一个信号，不看普通
    // 的 revision：那个在改背景 / 开关网格时也会动，跟着换会把用户正摆着的草稿冲掉。
    val resetRevision = HomeLayoutResetRevision.current
    LaunchedEffect(resetRevision) {
        if (resetRevision == 0 || !editing.on) return@LaunchedEffect
        editing.draft = layoutStore.load(host.audience, host.quickRoutes, host.extraServices)
    }
    LaunchedEffect(Unit) { board.holdReorder(haptic) }

    // 底栏只采正文层。拖着的卡片画在正文层外面、又会经过底栏：这段时间退回整层，卡片才能透过底栏看到
    com.xjtu.toolbox.ui.glass.SampleForGlassBar(
        pageBackdrop.takeIf { collapsible },
        com.xjtu.toolbox.ui.components.LocalPageVisible.current.value && !session.draggingTile && !board.ghostSettling,
    )
    val barBottomPx = with(density) { (contentTopPadding + BAR_HEIGHT).toPx() }
    val dragLayerModifier = board.gestureModifier(searching, collapsible, barBottomPx, haptic)

    Box(
        modifier.pageRoot(board, dragLayerModifier, stored),
    ) {
        // ── 内容层：背景 + 滚动内容，整层录进 pageBackdrop 给顶栏渐变模糊与圆钮采样 ──
        // 只在有顶栏（需要采样）时录，见上面的 collapsible
        Box(
            Modifier
                .matchParentSize()
                .then(if (collapsible) pageBackdrop?.recordInto(Modifier) ?: Modifier else Modifier),
        ) {
            CardGroupBackground(look)
            CardGroupScroll(env, scrollBehavior, contentTopPadding, extraBottomPadding, collapsible, masthead) { mastheadPx = it }
            HomeSearchLayer(searching, contentTopPadding + BAR_HEIGHT, searchContent)
        }

        // 编辑态顶栏（取消 / 设置 / 保存）不需要宿主给按钮，所以这一端没有 topActions 也要画，
        // 否则桌面、Web 长按进了编辑态就出不来了。顶栏本体与经典版共用（见 HomeTopBar）：
        // 两套布局切换时它不该跟着换，功能区只换头卡以下。
        if (collapsible || editShown) {
            HomeTopBar(
                progress = progress,
                topInset = contentTopPadding,
                pageBackdrop = pageBackdrop.takeIf { collapsible },
                onTapCollapsed = { scope.launch { scroll.animateScrollTo(0) } },
                actions = topActions,
                searchContent = topBarSearch,
                searching = searching,
                editing = editShown,
                onSaveEdit = { board.saveAndQuitEdit() },
                // 齿轮 = 在原地打开「主页设置」抽屉：不跳设置页、编辑态不关闭，
                // 手上的草稿原样留着，关掉抽屉接着摆
                onHomeSettings = { host.onOpenHomeSettings() },
                alignWithGreeting = masthead,
            )
        }

        CardGroupGhost(env)

        LaunchedEffect(session.active) {
            if (!session.active) return@LaunchedEffect
            board.maintainWhileActive(edgePx = with(density) { 104.dp.toPx() }, maxStepPx = with(density) { 14.dp.toPx() })
        }
        LaunchedEffect(editShown) { anchor.holdAnchor(editShown, visibleGroups) }

        // ── 删除组、往组里加功能这几个弹窗 ──
        // 组标题行删除按钮点出来的二次确认：默认组不许删（删了就回不来）
        editing.confirmDeleteGroup?.let { group ->
            // 组里有的功能别处已经没有卡了：删组时把它们各留一张，挪进剩下的第一组
            val keep = layout.lastTilesIn(group.id)
            val into = layout.groups.firstOrNull { it.id != group.id }
            DeleteGroupDialog(
                group = group,
                kept = keep.mapNotNull { faces[it.routeId]?.title },
                intoTitle = into?.title?.ifBlank { "未命名分组" },
                onDismiss = { editing.confirmDeleteGroup = null },
                onConfirm = {
                    board.update { if (into != null) it.removeGroupKeepingLast(group.id, into.id) else it.removeGroup(group.id) }
                    editing.confirmDeleteGroup = null
                },
            )
        }
    }
}

@Composable
private fun rememberCardFaces(host: HomeHost, catalog: List<AppService>, honored: Set<HomeCard>): State<Map<String, HomeServiceRow>> {
    // 配色随应用主题变化，不能放进 remember。
    val colorByKey = catalog.associate { it.route.id to serviceTint(it) }
    // 功能状态就地附在组件里，不另设展示区。这一端打不开的入口直接不进 faces，它那些块就自然不画
    // （桌面、Web 各自声明能开哪些）。
    // 按宿主记住、状态变了才重算：卡面数据里带着点击闭包，每次重组都新建的话几十张卡永远「参数变了」，
    // 进出编辑态、页面露出这类与卡面无关的变化也会让每张卡整块重组。宿主换了（切账号）就整份重建，
    // 不会留住旧闭包。
    // 点击闭包按入口只建一次：状态刷新时只有数据真变了的那几张卡参数不同，其余照旧跳过
    val clicks = remember(host, catalog) { TileClicks.of(host, catalog) }
    return remember(host, catalog, colorByKey, honored, clicks) {
        derivedStateOf { buildFaces(host, catalog, colorByKey, honored, clicks) }
    }
}

/**
 * 卡片组的背景、卡片材质与玻璃采样源：只随设置与主题变化，和拖拽、滚动无关。
 * [material] 与 [glassHasDetail] 的含义见 [rememberCardGroupLook] 里的说明。
 */
private class CardGroupLook(
    val backgroundMode: String,
    val backgroundImage: String,
    val backgroundBlur: Int,
    /** 壁纸上盖的主题底色透明度（绘制阶段读）；没有壁纸为 null。 */
    val wallpaperCover: (() -> Float)?,
    val cardCorner: Dp,
    val material: HomeCardMaterial,
    val glassHasDetail: Boolean,
    val recordTileLayer: Boolean,
    val tileBackdrop: LayerBackdrop,
    val clearBackdrop: LayerBackdrop,
    val glass: WallpaperGlass,
    /** 背景层的主题底色（没有壁纸时顶栏与卡片透出来的就是它）。 */
    val barSurface: Color,
) {
    val liquid get() = material != HomeCardMaterial.Solid
    val refraction get() = material == HomeCardMaterial.Refraction
    val tileGlass: WallpaperGlass? get() = glass.takeIf { recordTileLayer }
    val sampleBackdrop: Backdrop? get() = tileBackdrop.takeIf { recordTileLayer }
}

@Composable
private fun rememberCardGroupLook(
    settings: SettingsStore,
    layoutStore: HomeLayoutStore,
    settingsRevision: Int,
    revision: Int,
): CardGroupLook {
    // 背景样式：主题底色 / 主题色渐变 / 自定义图片（取值与经典版同一套字符串）
    val systemAvailable = LocalSystemWallpaperAvailable.current
    val backgroundMode = remember(settingsRevision, systemAvailable) {
        settings.homeBackground.takeUnless { it == "system" && !systemAvailable } ?: HomeLayoutStore.BACKGROUND_SOLID
    }
    // 只有自定义图片这一档才去读那串 Base64（完整壁纸能有几百 KB）：其余两档读了也没人用，
    // 别让每次设置变更都白扛一次大字符串
    val backgroundImage = remember(settingsRevision, backgroundMode) {
        if (backgroundMode == HomeLayoutStore.BACKGROUND_IMAGE) settings.homeWallpaperImage else ""
    }
    val backgroundBlur = remember(settingsRevision) { settings.homeWallpaperBlur }
    val backgroundOpacity = remember(revision) { layoutStore.backgroundOpacity }
    // 卡片圆角（主页设置里那条滑条）；默认 22dp，实际还会被「边长 × 12」夹住
    val cardCorner = remember(revision) { layoutStore.cardCorner }.dp

    /**
     * 背景上**真的有壁纸可糊**吗：只有「自定义图片」且图还在时才是。
     *
     * 液态玻璃在纯色 / 渐变上把白费的离屏采样都关掉：模糊（`blur`，糊不出信息）与折射
     * （`lens`，折的是一张纯色底，看不出弯光）——活力（光感）、高光、轮廓、投影仍然保留，
     * **这一档还不铺底色**（卡片完全透明，只剩轮廓高光与投影，见 `HomeTileFaceBox`；
     * 染色只留在角标 `CountBadge`）与 `LocalHomeGlassBlur`。顶栏那条模糊带不受影响：它采的是
     * **内容层**，纯色下也照样有内容可糊。
     */
    val hasWallpaper = backgroundMode == HomeLayoutStore.BACKGROUND_IMAGE && backgroundImage.isNotEmpty()
    // 壁纸上盖主题底色，盖到正文看得清为止（见 WallpaperCover）；字一律照主题走
    val wallpaperCover = if (hasWallpaper) rememberWallpaperCover(backgroundImage, backgroundOpacity) else null
    /**
     * 壁纸被自己那条「模糊程度」糊到没有细节了（≥ [SettingsStore.HOME_WALLPAPER_BLUR_HIDES_GLASS]）。
     *
     * 那时卡片能折 / 能糊的东西也已经被抹平：再跑一遍模糊与折射，画出来的和「薄色底」几乎
     * 分不出，而这两层是全页最贵的。所以按纯色 / 渐变同一套处理（2026-11 按需求补的这一档）。
     */
    val wallpaperBlurredOut = hasWallpaper && backgroundBlur >= SettingsStore.HOME_WALLPAPER_BLUR_HIDES_GLASS
    /**
     * 卡片那层玻璃**还能不能看出模糊 / 折射**：有壁纸、且壁纸还有细节。
     *
     * 卡片与幽灵块采的是**背景层**：有细节才采样；折不折再看「液态折射」开关（见 [homeCardMaterial]）。
     * 顶栏圆钮、悬浮球、组删除钮采的是**内容层**（卡片、文字都在里面），那里永远有东西可折，
     * 所以它们恒采样 + 恒折射（见 `HomeBarIconButton` / `GroupDeleteButton`）。
     */
    val glassHasDetail = hasWallpaper && !wallpaperBlurredOut
    val refractionOn = remember(revision) { layoutStore.liquidRefraction }
    val material = homeCardMaterial(hasWallpaper, glassHasDetail, refractionOn)
    // 默认背景是白色实底；自定义图片是玻璃
    val liquid = material != HomeCardMaterial.Solid
    // 背景层的离屏层：**只在真有人要采时才录**（`layerBackdrop` 是一次整屏离屏渲染）。
    // 卡片在纯色 / 渐变上（或壁纸已糊成色块）不采样：`drawBackdrop(sampling = false)` 跳过「录采样层」
    // 那一段、也不建离屏层，这一档就是为省性能（见 `HomeTileFaceBox`）。
    //
    // 2026-11 这一档**去掉了 `|| editing.on`**：以前编辑态为了组标题行那个 30dp 的删除圆钮、
    // 还有拖拽幽灵块能糊一下，在没有壁纸细节的背景上也强行录这一层——等于为了几个小圆钮每帧
    // 多渲染一整屏。现在它们跟卡片同一条规则：没细节可糊就走薄色兜底（编辑态因此少了一整屏离屏渲染）。
    val recordTileLayer = liquid && glassHasDetail

    // 卡片柔光玻璃的采样源：背景层（主题底色 + 壁纸）另录一份**预先糊好**的副本，所有卡片共用。
    // 背景不随滚动变，带 RenderEffect 的这一层在 HWUI 里会被单独缓存成一张纹理：滚动时卡片只是
    // 平移着贴它，不再每帧每张卡各跑一遍模糊与折射（以前滚动卡顿的主因）。
    val frostRadius = with(LocalDensity.current) { WallpaperGlassBlur.toPx() }
    val frostLayer = rememberGraphicsLayer()
    remember(frostLayer, frostRadius) { frostLayer.renderEffect = BlurEffect(frostRadius, frostRadius, TileMode.Clamp) }
    val tileBackdrop = rememberLayerBackdrop(frostLayer, onDraw = FrostOnDraw)
    // 卡片玻璃的快照源（见 WallpaperGlass）：背景层另录一份原样的，背景一变就抓一张清晰、一张模糊的快照，
    // 卡片直接拿快照画，滚动时不再每张卡各开离屏层
    val clearLayer = rememberGraphicsLayer()
    val glass = rememberWallpaperGlass(
        clearLayer,
        // 卡片不采样（纯色，或壁纸已被糊平）时不抓
        enabled = recordTileLayer,
        frostRadius = if (material == HomeCardMaterial.Refraction) LiquidGlassBlur else WallpaperGlassBlur,
    )
    val clearBackdrop = rememberLayerBackdrop(clearLayer, onDraw = glass.recordBackground)
        .also { it.onRecorded = glass::markDirty }
    return CardGroupLook(
        backgroundMode = backgroundMode,
        backgroundImage = backgroundImage,
        backgroundBlur = backgroundBlur,
        wallpaperCover = wallpaperCover,
        cardCorner = cardCorner,
        material = material,
        glassHasDetail = glassHasDetail,
        recordTileLayer = recordTileLayer,
        tileBackdrop = tileBackdrop,
        clearBackdrop = clearBackdrop,
        glass = glass,
        barSurface = MiuixTheme.colorScheme.surface,
    )
}

/** 首帧只组合视口里看得到的组，其余先用同高空位占住，之后每帧接一组（见 [StagedGroup]）。 */
@Stable
private class GroupStaging(
    val firstGroups: Int,
    val composed: MutableIntState,
    /** 进过视口附近（下方一屏以内）的组；首屏以外的组只在这里面才组合真内容（见 StagedGroup） */
    val nearGroups: SnapshotStateSet<String>,
    val nearLimitPx: Float,
    val windowHeight: Int,
    /** 卡片区宽度：量到之前按窗口宽减两侧边距估（整页铺满窗口时就是准的），量到之后以实测为准 */
    val estimatedBoardWidth: Float,
)

@Composable
private fun rememberGroupStaging(
    visibleGroups: List<HomeGroup>,
    editShown: Boolean,
    scroll: ScrollState,
    density: Density,
): GroupStaging {

    // 首帧只组合视口里看得到的组，其余先用同高空位占住，之后每帧接一组。
    // 估算把卡片区当作从屏幕顶开始（实际更靠下），宁可多组合、不会让看得见的组空着。
    val window = LocalWindowInfo.current.containerSize
    val estimatedBoardWidth = (window.width - with(density) { 32.dp.roundToPx() }).toFloat()
    val firstGroups = remember {
        if (window.height <= 0) return@remember Int.MAX_VALUE
        val boardWidth = estimatedBoardWidth.toInt()
        val gap = with(density) { GROUP_GAP.roundToPx() }
        var budget = window.height + scroll.value
        var count = 0
        for (group in visibleGroups) {
            if (budget <= 0) break
            budget -= gap + density.groupRestHeightPx(group, if (editShown) 1f else 0f, boardWidth)
            count++
        }
        count
    }
    val composedGroups = remember { mutableIntStateOf(firstGroups) }
    // 进过视口附近（下方一屏以内）的组；首屏以外的组只在这里面才组合真内容（见 StagedGroup）
    val nearGroups = remember { androidx.compose.runtime.mutableStateSetOf<String>() }
    val nearLimitPx = window.height * 2f
    val groupCount = rememberUpdatedState(visibleGroups.size)
    LaunchedEffect(Unit) {
        while (composedGroups.intValue < groupCount.value) {
            withFrameNanos { }
            composedGroups.intValue++
        }
        composedGroups.intValue = Int.MAX_VALUE
    }
    return GroupStaging(firstGroups, composedGroups, nearGroups, nearLimitPx, window.height, estimatedBoardWidth)
}

/** 各子块共用的只读输入：本次组合里的宿主、目录、材质、卡面与拖拽编排状态。 */
private class CardGroupEnv(
    val host: HomeHost,
    val honored: Set<HomeCard>,
    val catalog: List<AppService>,
    val look: CardGroupLook,
    val board: CardGroupBoard,
    val staging: GroupStaging,
    val faces: Map<String, HomeServiceRow>,
    val editShown: Boolean,
    val groupVisible: (HomeGroup) -> Boolean,
)

/** 页面根 Box 的修饰符：挂手势层、量页面根坐标，常规态长按空白处进编辑态。 */
@Composable
private fun Modifier.pageRoot(board: CardGroupBoard, dragLayer: Modifier, stored: HomeLayout): Modifier {
    val session = board.session
    val editing = board.editing
    return fillMaxSize()
        .then(dragLayer)
        .onGloballyPositioned {
            // 页面根局部坐标系的基准：组区原点与组顶都按它换算。
            // 用 positionInRoot 而不是 boundsInRoot().topLeft：后者默认按**裁剪边界**取框，
            // 节点被滚出一半时会拿到被夹住的值（首页网格区就是这么拿到"冻住的"原点的）。
            session.pageOrigin = it.positionInRoot()
            // 活坐标：起手时现场算组区原点用（见 session.refreshBoardFromCoordinates）
            session.rootCoords = it
            board.pageSize = Offset(it.size.width.toFloat(), it.size.height.toFloat())
        }
        .then(
            // 长按空白处进编辑态；已经有手势的地方（组件、头卡）自己吃掉了指针，不受影响
            if (editing.on) {
                Modifier
            } else {
                Modifier.combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = { editing.begin(stored) },
                )
            },
        )
}

/** 拖拽幽灵块：跟手画在最上层；松手时飞向落点（或飞回起手位置）再消失。 */
@Composable
private fun CardGroupGhost(env: CardGroupEnv) {
    val board = env.board
    val look = env.look
    // 几何表按**函数**传：不拖动时幽灵自己早退，几何表就一次都不用算（传值的话参数在
    // 调用点就求值了，等于每次重组都白算一遍整张表）
    CompositionLocalProvider(LocalWallpaperGlass provides look.tileGlass) {
        HomeDragGhost(
            session = board.session,
            faces = env.faces,
            liquid = look.liquid,
            refraction = look.refraction,
            backdrop = look.sampleBackdrop,
            // 幽灵块是卡片的预览，跟卡片同一条规则
            blurGlass = look.glassHasDetail,
            cardCorner = look.cardCorner,
            geometry = { board.dragGeometry },
            settling = board.ghostSettling,
            settleValue = { if (board.ghostArmed) board.ghostSettle.value else board.ghostPath[0] },
            settlePath = board.ghostPath,
            editProgress = board.motion.editProgress,
        )
    }
}

/** 背景层：主题底色 +（可选）壁纸。卡片的柔光玻璃采它糊好的副本。 */
@Composable
private fun BoxScope.CardGroupBackground(look: CardGroupLook) {
    val recordTileLayer = look.recordTileLayer
    val glass = look.glass
            // 只在「液态玻璃开着、且背景上真有壁纸」时才录（见 `recordTileLayer`）。
            // 自带一层 graphicsLayer：滚动内容每帧重录时不连带重录背景，糊好的那张纹理才能一直复用
    Box(
        Modifier
            .matchParentSize()
            .graphicsLayer()
            // 壁纸快照就绪后卡片直接贴快照，卸掉带 BlurEffect 的整屏离屏层，减轻编辑态与滚动负担
            .then(if (recordTileLayer && !glass.ready) Modifier.layerBackdrop(look.tileBackdrop) else Modifier)
            .then(
                if (recordTileLayer) {
                    Modifier
                        .layerBackdrop(look.clearBackdrop)
                        .onGloballyPositioned { glass.coordinates = it }
                } else {
                    Modifier
                },
            ),
    ) {
        Box(Modifier.matchParentSize().background(look.barSurface.copy(alpha = if (look.backgroundMode == "system") 0.80f else 1f)))
        when (look.backgroundMode) {
            HomeLayoutStore.BACKGROUND_IMAGE -> {
                if (look.backgroundImage.isNotEmpty()) {
                    HeroCustomBackground(
                        imageData = look.backgroundImage,
                        modifier = Modifier.matchParentSize(),
                        blur = look.backgroundBlur,
                    )
                    val cover = look.wallpaperCover
                    if (cover != null) {
                        Spacer(Modifier.matchParentSize().drawBehind { drawRect(look.barSurface, alpha = cover()) })
                    }
                }
            }
            // 「主题色渐变」选项已删：老存档里还是这个值时按默认底色画（不再铺渐变）。
            // 主题底色：上面那层 surface 已经铺好了
            else -> Unit
        }
    }
}

/** 滚动内容：刊头、头卡、卡片组、新建分组与页尾。编辑态整页收拢，补偿的滚动欠账垫在摆放位置上。 */
@Composable
private fun CardGroupScroll(
    env: CardGroupEnv,
    scrollBehavior: CouiTopBarScrollBehavior?,
    contentTopPadding: Dp,
    extraBottomPadding: Dp,
    collapsible: Boolean,
    masthead: Boolean,
    onMastheadHeight: (Int) -> Unit,
) {
    val board = env.board
    val host = env.host
    val motion = board.motion
    // 下拉刷新（#950），同经典布局：只包滚动这一列，圈出在顶栏下面
    HomePullRefresh(host, contentTopPadding + if (collapsible) BAR_HEIGHT else 0.dp) {
    Column(
        Modifier
            .fillMaxSize()
            // 编辑态整页收拢：所有卡片当一个整体往屏幕中部缩（同 HyperOS 桌面），捏合时跟手
            .graphicsLayer {
                val s = 1f - (1f - EDIT_BOARD_SCALE) * motion.boardProgress()
                // 轴心偏下：收拢的同时整体往下沉一点，上面给顶栏让出地方
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.62f)
                scaleX = s
                scaleY = s
            }
            .onGloballyPositioned { board.anchor.viewportCoords[0] = it }
            .then(if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier)
            .overScrollVertical()
            .verticalScroll(board.scroll)
            // 还没还进滚动值的补偿先垫在摆放位置上（见 scrollDebt）
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.place(0, -board.anchor.scrollDebt.roundToInt()) }
            }
    ) {
        Spacer(Modifier.height(contentTopPadding))
        // 编辑态把刊头与头卡压暗，视线落到卡片组上
        val dim = Modifier.graphicsLayer { alpha = 1f - 0.6f * motion.editProgress() }
        if (masthead) {
            // 顶栏那一排按钮先占住最上面，刊头大字从它下面开始
            if (collapsible) Spacer(Modifier.height(BAR_HEIGHT))
            EditorialMasthead(
                greeting = Greeting.of(),
                name = host.greetingName,
                dateLabel = host.dateLabel + SolarTerms.today()?.let { " · $it" }.orEmpty(),
                weekNumber = if (HomeCard.WEEK_NUMBER in env.honored) host.weekNumber else 0,
                status = host.statusLine,
                channelBadge = host.channelBadge,
                onChannelBadgeTap = host.onChannelBadgeTap,
                modifier = Modifier.enterOnce(0).onSizeChanged { onMastheadHeight(it.height) }.then(dim),
            )
        } else if (collapsible) {
            Spacer(Modifier.height(BAR_HEIGHT))
        }

        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = if (masthead) 6.dp else 8.dp)
                .then(dim)
        ) {
            // 通知、小贴士不再各占一张卡：并进头卡当一行，有通知时不出贴士
            val notices = host.bulletins.takeIf { HomeCard.BULLETIN_BAR in env.honored }.orEmpty()
            EditorialFrontPage(
                modifier = Modifier.enterOnce(0),
                host = host,
                inbox = host.inbox.takeIf { HomeCard.INBOX in env.honored },
                notices = notices,
                tips = notices.isEmpty() && HomeCard.TIPS in env.honored,
            )
        }

        CardGroupBoardColumn(env)

        // 「新建分组」和角标、标题区走同一根装饰进度，高度连续展开。单独给它一条展开动画的话，
        // 页面滚在最底下时它的时间线和滚动补偿对不上，会闪现一下又被顶走
        Box(
            Modifier
                .clipToBounds()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val height = (placeable.height * motion.chromeProgress().coerceIn(0f, 1f)).roundToInt()
                    layout(placeable.width, height) { placeable.place(0, 0) }
                }
                .graphicsLayer { alpha = motion.chromeProgress().coerceIn(0f, 1f) },
        ) {
            // 新组不预填名字：空标题常规态整行不画，编辑态显示「未命名分组」占位
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = GROUP_GAP)) {
                AddGroupRow { if (board.editing.on) board.update { it.addGroup(HomeGroup(id = newGroupId())) } }
            }
        }
        host.gapNote?.let { note ->
            Spacer(Modifier.height(SECTION_GAP))
            GapNote(note)
        }
        Spacer(Modifier.height(SECTION_GAP + extraBottomPadding + 8.dp))
    }
    }
}

/**
 * 卡片组本体。容器是拖拽命中的唯一回读基准：padding 之后的网格区。
 * boardOrigin/boardWidth 是**页面根局部**量；几何表以它为原点算板内坐标（纯数据，不含测量量）。
 */
@Composable
private fun CardGroupBoardColumn(env: CardGroupEnv) {
    val board = env.board
    val session = board.session
    // 拖拽期间用 heightIn(min = 快照总高) 把页面总高钉住：否则拖走一块源组变矮、页面变短，
    // 滚动被夹回上界，视觉上会跳。
    val boardMinHeight = board.boardMinHeight(LocalDensity.current)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = boardMinHeight)
            .padding(horizontal = 16.dp)
            .onGloballyPositioned { coords ->
                // 活坐标对象留好（拖拽期间靠它现读原点，见 refreshBoardFromCoordinates），
                // 顺带回填一份数值：只当兜底——滚动时这个回调不保证每帧都到，别拿它当
                // 跟随滚动的依据。位置一律用 positionInRoot()：它读的是布局位置，
                // 而 boundsInRoot() 默认会被滚动容器的裁剪边界夹住——网格区顶一滚出
                // 视口，拿到的就是「视口顶」，原点从此冻住（「滚过大卡片后网格不再
                // 随滚动变化」就是这么来的）。
                session.boardCoords = coords
                session.boardOrigin = coords.positionInRoot() - session.pageOrigin
                session.refreshBoardFromCoordinates()
                if (coords.size.width > 0) session.boardWidth = coords.size.width.toFloat()
            },
    ) {
        // 拖动中起手时的组一个都不藏：命中和几何按起手的组算（session.baseGroups），
        // 预览把某组搬空就藏掉它的话，下面的组会顶上来，画出来的和命中的不是同一组。松手即藏（baseGroups 已清空）
        val heldGroups = session.baseGroups.mapTo(HashSet()) { it.id }
        board.liveLayout.groups.filter { env.groupVisible(it) || it.id in heldGroups }.forEachIndexed { index, group ->
            // key 定身份：组重排时子树连同动画状态一起平移，不销毁重建
            key(group.id) { CardGroupItem(env, index, group) }
        }
    }
}

/** 一组的外框：量出自己的顶边、离屏太远就不画，真内容由 [StagedGroup] 分帧组合。 */
@Composable
private fun CardGroupItem(env: CardGroupEnv, index: Int, group: HomeGroup) {
    val board = env.board
    val anchor = board.anchor
    val staging = env.staging
    val window = staging.windowHeight
    // 这一组此刻在不在屏幕附近。不在就不画：卡片的图层不进这一页的图层树。
    // 首页是整列排出来的，屏幕外的卡也都留在树里，而这棵树每帧要被各处玻璃的采样重放很多遍
    val groupCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val groupMoved = remember { mutableIntStateOf(0) }
    // 这一组挪到了屏幕高度的哪一档（四分之一屏一档）：换档才通知重画，不每帧写状态
    fun noteBand() {
        val c = groupCoords[0]?.takeIf { it.isAttached } ?: return
        val band = kotlin.math.floor(c.positionInRoot().y / (window * 0.25f).coerceAtLeast(1f)).toInt()
        if (band != groupMoved.intValue) groupMoved.intValue = band
    }
    // 滚动时位置回调不保证每帧都到，这里按滚动量再补一次
    LaunchedEffect(Unit) { snapshotFlow { board.scroll.value }.collect { noteBand() } }
    Column(
        // 记下这一组的实际顶边（页面坐标）：进编辑态时拿它当滚动锚点，
        // 把「编辑态补出来的标题行 / 空组」造成的内容位移补回去
        Modifier.drawWithContent {
            // 换档（滚动、重排）才重新判断
            groupMoved.intValue
            val c = groupCoords[0]?.takeIf { it.isAttached }
            val near = c == null || window <= 0 || run {
                val top = c.positionInRoot().y
                top < window * 1.35f && top + c.size.height > -window * 0.35f
            }
            if (near) drawContent()
        }.onGloballyPositioned { coords ->
            groupCoords[0] = coords
            noteBand()
            // 量在整页缩放之前的坐标里：缩放只是画出来的效果，不该被当成版面位移去补滚动
            val top = anchor.viewportCoords[0]?.takeIf { it.isAttached }
                ?.localPositionOf(coords, Offset.Zero)?.y
                ?: (coords.positionInRoot().y - board.session.pageOrigin.y)
            anchor.groupTops[group.id] = top
            // 进到视口下方一屏以内就记下（只增不减），这一组才组合真内容
            if (top < staging.nearLimitPx && group.id !in staging.nearGroups) staging.nearGroups += group.id
            // 这一帧属于哪种状态，就记到哪一份「切换前的样子」里
            if (!env.editShown) anchor.idleTops[group.id] = top else anchor.editTops[group.id] = top
        },
    ) {
        Spacer(Modifier.height(if (index == 0) FIRST_GROUP_GAP else GROUP_GAP))
        StagedGroup(
            index = index,
            composed = staging.composed,
            firstScreen = staging.firstGroups,
            near = { group.id in staging.nearGroups },
            placeholder = { HomeGroupPlaceholder(group, board.motion.chromeProgress) },
        ) {
            CompositionLocalProvider(LocalWallpaperGlass provides env.look.tileGlass) {
                CardGroupSection(env, index, group)
            }
        }
    }
}

/** 一组的内容：[HomeGroupSection] 接上拖拽编排、编辑动作与材质。 */
@Composable
private fun CardGroupSection(env: CardGroupEnv, index: Int, group: HomeGroup) {
    val board = env.board
    val session = board.session
    val look = env.look
    val editing = board.editing
    HomeGroupSection(
        group = group,
        faces = env.faces,
        editing = editing.on,
        headerEditing = env.editShown,
        liquid = look.liquid,
        refraction = look.refraction,
        backdrop = look.sampleBackdrop,
        // 卡片能不能糊：没有可糊的细节（纯色 / 渐变，或壁纸已被糊平）时关掉
        blurGlass = look.glassHasDetail,
        cardCorner = look.cardCorner,
        resizeSpan = board::resizeSpan,
        // 付款码大卡的二维码：用餐时段才真去取（原「小组件」那套能力）
        paymentCode = { env.host.paymentCode() },
        session = session,
        budgetRows = board.rowBudget?.get(group.id),
        // 接收高亮：手指把这一组当落点，且它不是拖拽源组
        receiving = session.draggingTile &&
            board.targetGroup == group.id &&
            session.sourceGroupId != group.id,
        // 传 lambda：手指位置与回弹动画逐帧变化，只在绘制阶段读，不让整页逐帧重组
        reorderLift = board.reorderLift(group.id),
        reorderShift = board.reorderShiftMap[group.id] ?: 0f,
        reorderPush = { board.reorderPush(group.id) },
        editProgress = board.motion.editProgress,
        chromeProgress = board.motion.chromeProgress,
        ghostCell = { board.ghostCenterIn(group.id) },
        onOpen = { it.onClick() },
        // 长按卡片 = 拿起来挪（手势层接手，见 idleGrab），卡片自己的长按不再进编辑态
        onStartEdit = {},
        onRename = { title -> board.update { it.renameGroup(group.id, title) } },
        onAddTile = { editing.addTo = group },
        addTileMenu = {
            TilePickerPanel(
                expanded = editing.addTo?.id == group.id,
                // 全目录都列：组内已经有的功能**照样可以再加一块**（2026-11 按需求取消了
                // 「一组里同一功能只能一个」的限制，常用功能本来就是同路由的第二块）
                candidates = env.catalog,
                onDismiss = { editing.addTo = null },
                onPick = { service ->
                    board.update { it.addTile(group.id, service.route.id, it.nextTileId(group.id, service.route.id)) }
                    editing.addTo = null
                },
            )
        },
        onDeleteGroup = { editing.confirmDeleteGroup = group },
        // 每个功能至少留一块：最后一块拦下，不然这个功能就从首页消失了
        onRemoveTile = { tileId -> board.removeTile(tileId, env.faces) },
        // 功能卡各自错峰起跳，避免再叠加整组的上浮；按组序整组顺延，全页从上到下连成一串（#424）。
        enterIndex = index,
        boardWidthPx = { session.boardWidth.takeIf { it > 0f } ?: env.staging.estimatedBoardWidth },
        modifier = Modifier,
    )
}

/**
 * 第 [index] 组什么时候组合真内容：首屏那几组（[firstScreen]）随分帧补组轮到就组合；其余的要等它
 * 进到视口附近（[near]）。远处的组一直是同高空位——首页再长，切过来、进编辑态时也只组合看得见的那些。
 * 拖拽、落点都按模型几何算，不依赖真实节点，空位不影响。只有轮到的那一组重组。
 */
@Composable
private fun StagedGroup(
    index: Int,
    composed: IntState,
    firstScreen: Int,
    near: () -> Boolean,
    placeholder: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val ready by remember(index, composed, firstScreen) {
        derivedStateOf { index < composed.intValue && (index < firstScreen || near()) }
    }
    if (ready) content() else placeholder()
}

/** 采样副本的录制方式：与默认那份不是同一个对象，`layerBackdrop` 才会照常把清晰的背景画上屏，只把副本拿去糊。 */
private val FrostOnDraw: ContentDrawScope.() -> Unit = {
    // 性能探针：背景层被重录（随后整张预糊副本要重新模糊）
    androidx.compose.ui.util.trace("xjtu:draw:homeFrost") { drawContent() }
}

/** 拖拽幽灵块的绘制层次：压在顶栏与所有卡片之上。 */
private const val GHOST_Z_INDEX = 20f


/**
 * 拖动中幽灵块的比例 / 不透明度：略微放大、略透，读作「被拿起来了」。
 * 松手后在落位途中补回真身的比例与不透明（否则换真身那一下会跳）。
 */
private const val GHOST_DRAG_SCALE = 1.04f
private const val GHOST_DRAG_ALPHA = 0.92f

/**
 * 编辑态的那点临时状态：草稿布局、正在编辑的组、正在加功能的组。
 *
 * 单独抽出来是因为首页里到处都要改它，塞成十几个 `var` 会让 [HomeScreen] 读不下去；
 * 拖拽过程中的那些位置不在这里，在 [HomeDragSession]。
 */
/** 只留 [routes] 里的块；没有要去掉的就原样返回。 */
/**
 * 把 [stored] 里这一端不显示的卡片（路由不在 [shown] 里）带回这份布局：留在原来的组里、保持原尺寸，
 * 原位置还空着就放回原位，被挪进来的卡片占了才取组里第一个空位。
 * 显示用的布局只滤卡片、不滤组，组不在了就是用户删的：连同里面看不见的卡片一起删，不补回来。
 */
internal fun HomeLayout.keepingHidden(stored: HomeLayout, shown: Set<String>): HomeLayout {
    val have = groups.flatMapTo(HashSet()) { g -> g.tiles.map { it.id } }
    return stored.groups.fold(this) { acc, group ->
        if (acc.group(group.id) == null) return@fold acc
        group.tiles.filter { it.routeId !in shown && it.id !in have }.fold(acc) { next, tile ->
            val free = next.group(group.id)?.tiles?.none { it.overlaps(tile) } == true
            if (free) next.copy(groups = next.groups.map { g -> if (g.id == group.id) g.copy(tiles = g.tiles + tile) else g })
            else next.addTile(group.id, tile.routeId, tile.id, tile.w, tile.h)
        }
    }
}

private fun HomeTile.overlaps(o: HomeTile): Boolean =
    x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h

private fun HomeLayout.onlyRoutes(routes: Set<String>): HomeLayout =
    if (groups.all { g -> g.tiles.all { it.routeId in routes } }) this
    else copy(groups = groups.map { g -> g.copy(tiles = g.tiles.filter { it.routeId in routes }) })

internal class HomeEditState {
    var on by mutableStateOf(false)
    var draft by mutableStateOf<HomeLayout?>(null)
    var addTo by mutableStateOf<HomeGroup?>(null)
    /** 等着二次确认删除的那一组（组标题行右侧的删除按钮点出来的）。 */
    var confirmDeleteGroup by mutableStateOf<HomeGroup?>(null)

    fun begin(stored: HomeLayout) {
        if (on) return
        draft = stored
        on = true
    }

    fun cancel() {
        on = false
        draft = null
        addTo = null
        confirmDeleteGroup = null
    }
}

/**
 * 默认组的 id：「常用功能」+ 各分类名（默认组的 id 就是分类名，见 `HomeLayoutDefaults`）。
 * 不许删（删了就再也回不来）。直接按分类枚举判定，不再为拿 id 重新生成一遍目录——
 * 那样既低效，又依赖「研究生组集 ⊆ 本科生」这个偶然事实。
 */
private fun defaultGroupIds(): Set<String> =
    ServiceCategory.entries.mapTo(mutableSetOf(HomeLayoutDefaults.QUICK_GROUP)) { it.name }

private fun newGroupId(): String = "custom-" + kotlin.random.Random.nextInt(100000, 999999)

/** 今日安排只放时间相关的信息；所有功能及其状态统一放在下面的卡片组里。 */
@Composable
@OptIn(ExperimentalFoundationApi::class)
private fun EditorialFrontPage(
    modifier: Modifier = Modifier,
    host: HomeHost,
    inbox: HomeInboxSummary?,
    notices: List<Bulletin> = emptyList(),
    tips: Boolean = false,
) {
    val tip = if (tips) {
        remember(TipsStore.revision, host.openableRouteIds) { TipsStore.today(openableRouteIds = host.openableRouteIds) }
    } else null
    // 必须处理的通知排在最上面，其余的和贴士垫底
    val urgent = notices.filter { it.level == BulletinLevel.CRITICAL || it.level == BulletinLevel.FORCE_UPDATE }
    val routine = notices - urgent.toSet()
    val scheduled = host.nextUp.takeIf { HomeCard.NEXT_UP in host.honoredCards }
    // 待办截止比下一节课 / 日程还早，就让它顶上「下一项」，待办那一行不再重复它
    val dueLead = HomeHero.dueLead(scheduled, inbox?.nextDue)
    val nextUp = dueLead ?: scheduled
    @Suppress("NAME_SHADOWING")
    val inbox = if (dueLead != null) inbox?.copy(nextTodo = null) else inbox
    val exam = host.glances.takeIf { HomeCard.GLANCE in host.honoredCards }
        ?.firstOrNull { it.route == AppRoute.Schedule }
    if (nextUp == null && inbox == null && exam == null && notices.isEmpty() && tip == null) return

    val look = rememberHeroLook()
    var showAppearance by remember { mutableStateOf(false) }
    val configure = { showAppearance = true }
    val mood = rememberLiquidMood(nextUp?.startAt, examSoon = exam != null, appearance = look.appearance)
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().liquidPaper()) {
            HeroWallpaper(look.appearance, mood, animated = !showAppearance, modifier = Modifier.matchParentSize())
            HeroBriefing(
                host, look, nextUp, exam, inbox,
                onConfigure = configure,
                urgent = urgent,
                routine = routine,
                tip = tip?.let { t -> { HomeTipRow(t, host::onRoute, remember(look) { HeroRowInk(look.ink, look.muted, look.rule) }) } },
            )
        }
    }
    if (showAppearance) {
        HeroAppearanceDialogHost(host, look, nextUp?.startAt, examSoon = exam != null, onDismiss = { showAppearance = false })
    }
}

// ── 编辑态的弹窗与幽灵块 ──

/**
 * 拖拽幽灵块：跟手画一块「和真组件一模一样」的预览；松手结算中改由吸附/回弹动画驱动。
 *
 * 只在移动卡片时出现；缩放没有幽灵（被缩那块自己跟手变大）。
 * 结算期 [HomeDragSession.mode] 已是 IDLE，但 [HomeDragSession.settling] 为真、
 * `base`/`tileId` 还留着——靠它们继续画到吸附动画播完。
 */
@Composable
private fun HomeDragGhost(
    session: HomeDragSession,
    faces: Map<String, HomeServiceRow>,
    liquid: Boolean,
    refraction: Boolean,
    backdrop: Backdrop?,
    /** 幽灵是卡片的预览，糊不糊跟卡片同一条规则（见 [HomeTileFaceBox]）。 */
    blurGlass: Boolean = true,
    /** 幽灵块的圆角也跟卡片走（同样按短边一半截断），松手换成真身时形状才对得上。 */
    cardCorner: Dp = 22.dp,
    /** 几何表按函数拿：本层早退时一次都不必求值（见调用处说明）。 */
    geometry: () -> HomeBoardGeometry,
    settling: Boolean,
    /** 落位中幽灵左上角此刻的位置（板内坐标）。 */
    settleValue: () -> Offset,
    /** 落位这一趟的起点与终点（板内坐标）。 */
    settlePath: Array<Offset>,
    /** 编辑态进度：拿起那一刻真身收到多小，幽灵就从多小起步。 */
    editProgress: () -> Float,
) {
    if (!session.draggingTile && !settling) return
    val face = session.routeId?.let { faces[it] } ?: return
    val board = geometry()
    if (!board.ready) return
    val density = LocalDensity.current
    val gapPx = with(density) { HomeTileGap.toPx() }
    val wPx = (session.sizeCells.x * board.colUnit - gapPx).coerceAtLeast(1f)
    val hPx = (session.sizeCells.y * board.rowUnit - gapPx).coerceAtLeast(1f)
    // 和卡片同一套截断：设置值不超过短边的一半 ⇒ 滑条到顶时幽灵也是圆饼
    val cornerRadius = cardCorner.coerceAtMost(with(density) { minOf(wPx, hPx).toDp() } / 2)

    // 幽灵两头都要和真身对上：拿起时从真身此刻的比例起步，松手后一边飞向落点、一边变回编辑态
    // 真身的比例与不透明——差一点，换手那一帧就会跳一下。落位的位置、缩放、透明度共用一个进度
    // （同 Launcher3 DragLayer.animateView：一条曲线一起走，缩放的终点是落点那个子视图的比例）。
    val startScale = remember { 1f - (1f - EDIT_TILE_SCALE) * editProgress() }
    val pickup = remember { Animatable(0f) }
    LaunchedEffect(Unit) { pickup.animateTo(1f, HomeGrabMotion) }

    Box(
        Modifier
            // 跟手阶段：手指 − 抓取点（视口坐标）。结算阶段的位置在下面的图层里给
            .offset {
                val p = if (settling) Offset.Zero else session.ghostOrigin
                IntOffset(p.x.roundToInt(), p.y.roundToInt())
            }
            .size(with(density) { wPx.toDp() }, with(density) { hPx.toDp() })
            .zIndex(GHOST_Z_INDEX)
            .graphicsLayer {
                // 拿起时略放大、略透；落位时补回真身的比例与不透明
                // 落位走完了多少：按离落点还剩的距离算，和位置同一根弹簧、同时到位
                val full = if (settling) {
                    val whole = (settlePath[1] - settlePath[0]).getDistance()
                    if (whole < 1f) 1f else (1f - (settlePath[1] - settleValue()).getDistance() / whole).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val lift = pickup.value
                val dragScale = startScale + (GHOST_DRAG_SCALE - startScale) * lift
                // 幽灵画在整页缩放的外面：自己乘上同一个比例，并把「绕中心缩」换成「绕左上角缩」
                val board = session.boardScale
                // 结算阶段：落位动画的当前值是板内坐标，画的时候才换到页面上——这时布局已经排完，
                // 读到的是页面这一帧的真实位置，途中被滚走也跟得上
                val at = if (settling) session.viewportNow(settleValue()) else Offset.Zero
                translationX = at.x + (board - 1f) * size.width / 2f
                translationY = at.y + (board - 1f) * size.height / 2f
                val dragAlpha = 1f + (GHOST_DRAG_ALPHA - 1f) * lift.coerceIn(0f, 1f)
                // 落位时回到真身此刻的比例：编辑态里卡片收了一圈，常规态是原大
                val rest = 1f - (1f - EDIT_TILE_SCALE) * editProgress()
                scaleX = (dragScale + (rest - dragScale) * full) * board
                scaleY = scaleX
                alpha = dragAlpha + (1f - dragAlpha) * full
            },
    ) {
        HomeTileFaceBox(
            face = face,
            w = session.sizeCells.x,
            h = session.sizeCells.y,
            liquid = liquid,
            refraction = refraction,
            backdrop = backdrop,
            blurGlass = blurGlass,
            cornerRadius = cornerRadius,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

/**
 * 删除分组的二次确认：整组连同里面的组件一起删，没法撤销。[kept] 是只在这组有卡的功能，
 * 每个各留一张挪进「[intoTitle]」。
 */
@Composable
private fun DeleteGroupDialog(group: HomeGroup, kept: List<String>, intoTitle: String?, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    MorphDialog(show = true, title = "删除分组", onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                "「${group.title.ifBlank { "未命名分组" }}」和里面的 ${group.tiles.size} 个组件将被一并删除，操作无法恢复。",
                style = MiuixTheme.textStyles.body2,
            )
            if (kept.isNotEmpty() && intoTitle != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "${kept.joinToString("、") { "「$it」" }}只在这组有卡，每个功能至少留一张，会挪到「$intoTitle」。",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(
                    text = "删除",
                    onClick = onConfirm,
                    modifier = Modifier.weight(1f),
                    colors = com.xjtu.toolbox.ui.components.appDangerTextButtonColors(),
                )
            }
        }
    }
}

/** 编辑态最下面的「新建分组」。 */
@Composable
private fun AddGroupRow(onClick: () -> Unit) {
    val ink = MiuixTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .border(1.dp, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = SinkFeedback(),
                onClick = onClick,
            )
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.Add,
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text("新建分组", fontSize = 14.sp, color = ink)
    }
}

/** 每个入口的两种打开方式，按入口建一次，卡面数据刷新时沿用同一组闭包。 */
private class TileClicks(
    val open: () -> Unit,
    /** 一镜到底：把「从这一块出发」的矩形交给宿主，ROM 支持 SharedViewKit 时走系统转场，不支持就落回 [open]。 */
    val openFrom: (SeamlessCardSource) -> Unit,
) {
    companion object {
        fun of(host: HomeHost, catalog: List<AppService>): Map<String, TileClicks> = catalog.associate { service ->
            service.route.id to TileClicks(
                open = { host.onRoute(service.route) },
                openFrom = { source -> host.onRouteSeamless(service.route, source) },
            )
        }
    }
}

/** 每个功能入口的卡面数据（状态、明细、配色、点击）；读宿主的状态与速览，放在 derivedStateOf 里算。 */
private fun buildFaces(
    host: HomeHost,
    catalog: List<AppService>,
    colorByKey: Map<String, Color>,
    honored: Set<HomeCard>,
    clicks: Map<String, TileClicks>,
): Map<String, HomeServiceRow> {
    val openable = host.openableRouteIds
    val withStats = HomeCard.CATEGORY_STATS in honored
    val glances = host.glances.takeIf { HomeCard.GLANCE in honored }
    val stats = host.stats
    return catalog
        .filter { openable == null || it.route.id in openable }
        .associate { service ->
            val id = service.route.id
            val glance = glances?.firstOrNull { it.route?.id == id && it.route != AppRoute.Schedule }
            // 速览格没接的端（或校园卡、校历这类让给速览格的）照样取全量状态，大卡才有东西可放
            val stat = HomeCards.statOf(id, stats) ?: stats[id]?.takeIf { it.value.isNotBlank() }
            val value = if (withStats) {
                stat?.value ?: glance?.let { g -> g.number?.let { yuanText(it.toFloat()) } ?: g.value }
            } else null
            val shown = value?.let { HomeStat(it, stat?.detail ?: glance?.caption) }
            val click = clicks.getValue(id)
            id to HomeServiceRow(
                key = id,
                icon = HomeIcons.of(service.route, service.iconName),
                title = service.title,
                subtitle = service.subtitle,
                color = colorByKey[id] ?: Color.Unspecified,
                onClick = click.open,
                onSeamlessClick = click.openFrom,
                stat = shown?.value,
                statDetail = shown?.detail,
                onLink = host::onOpenLink,
                tone = glance?.tone ?: HomeTone.NORMAL,
                lines = if (withStats) HomeCards.linesOf(id, stats) else emptyList(),
                // 插件页没有状态可给：大字放页面标题，小字放插件名
                heroIsTitle = service.pluginPage,
            )
        }
}

/**
 * 编辑态的两道守卫：返回键先退编辑（不退出页面），页面变得不可见（切走页签、被别的页盖住）时退出编辑并保存。
 * 可见性只在这里读：它一变只重组这一小块，不牵动整页。
 */
@Composable
private fun EditModeGuards(editing: Boolean, onExit: () -> Unit) {
    val pageVisible = LocalPageVisible.current.value
    val exit by rememberUpdatedState(onExit)
    BackHandler(enabled = editing && pageVisible) { exit() }
    LaunchedEffect(pageVisible) {
        if (!pageVisible) exit()
    }
}
