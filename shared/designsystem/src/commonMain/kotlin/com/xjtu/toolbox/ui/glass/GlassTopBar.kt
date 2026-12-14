package com.xjtu.toolbox.ui.glass

import com.xjtu.toolbox.ui.components.pageBackgroundColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.composed
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.xjtu.toolbox.ui.components.BackButton
import androidx.compose.foundation.layout.RowScope
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme

/**
 * 当前是不是玻璃风格。页面不直接拼玻璃顶栏，一律交给 [PageScaffold]；
 * 下面这些采样、留白工具是骨架和少数自管顶栏的容器（主界面、底栏页）用的。
 * 采样源别挂在整个 Scaffold 上（顶栏会采样自己，RenderThread 崩溃）；
 * 不跟着滚的横幅、筛选条要自己让出顶栏高度，别压在玻璃后面。
 */
val LocalGlassStyle = compositionLocalOf { false }

/** 二级页被用户放到了底栏上（没有上一级）：[com.xjtu.toolbox.ui.components.BackButton] 不画。 */
val LocalTabRoot = compositionLocalOf { false }

/** 这一页的玻璃采样源；经典风格时为 null。每页自己建一份，不借主界面的。 */
@Composable
fun rememberPageGlass(): LayerBackdrop? {
    val glassStyle = LocalGlassStyle.current
    val backdrop = rememberLayerBackdrop(cache = true)
    // COUI 顶栏的模糊采的是这一页正文，和 kyant 的采样层一起建；经典风格顶栏是实色，
    // 不必白录一层（非 Android 平台这里也返回 null）。
    val couiBackdrop = if (glassStyle) rememberCouiPageBackdrop(com.xjtu.toolbox.ui.components.LocalWallpaperBackdrop.current) else null
    couiPageBackdrops[backdrop] = couiBackdrop
    // 清理只跟随 backdrop 键：父源（共享壁纸）更换会重建 couiBackdrop，但键不变；
    // 若把 couiBackdrop 也放进 effect 键，旧 effect 的清理会删掉刚登记的新值。
    DisposableEffect(backdrop) {
        onDispose { couiPageBackdrops.remove(backdrop) }
    }
    return if (glassStyle) backdrop else null
}

/** 页面的 COUI 采样源，键是这一页的 kyant 采样层；见 [rememberPageGlass]。 */
private val couiPageBackdrops = mutableMapOf<LayerBackdrop, CouiPageBackdrop?>()

/**
 * 取 [glass] 这一页的 COUI 采样源：null = 经典风格 / 非 Android / 页面没有建。
 * 顶栏拿它决定是铺 COUI 渐变模糊还是画实色底。
 */
fun couiPageBackdropFor(glass: LayerBackdrop?): CouiPageBackdrop? =
    if (glass == null) null else couiPageBackdrops[glass]

/**
 * 录下这一层作为采样源；[backdrop] 为 null 时什么都不做。
 * 同时让内容跟着顶栏折叠走：页面按稳定的最大留白排版，实际矮多少就在布局阶段上移多少。
 */
fun Modifier.glassSource(backdrop: LayerBackdrop?): Modifier {
    if (backdrop == null) return this
    val couiBackdrop = couiPageBackdrops[backdrop]
    // 旧的 kyant 采样层已经没人消费了（顶栏用 COUI 那层、切换条改胶囊后不再取样），
    // 这里只挂 COUI 的采样节点，页面不再多录一份整屏离屏图。
    return this
        .then(if (couiBackdrop != null) couiBackdrop.recordInto(Modifier) else Modifier)
        // 页面使用纯色时把底色录进采样层，使用共享壁纸时透出外层图片。
        .composed { background(pageBackgroundColor) }
        .shiftUpBy {
            val follow = topBarFollows[backdrop] ?: return@shiftUpBy 0.dp
            follow.stable - follow.current()
        }
}

/**
 * 内容往上挪 [amount]（布局阶段算），高度补上同样的量，底边不动。
 * 高度必须随位移变：固定多量一截的话，折叠后内容底部会落到可视区外面、滑不到。
 */
private fun Modifier.shiftUpBy(amount: () -> Dp): Modifier =
    this.layout { measurable, constraints ->
        val shift = amount().roundToPx().coerceAtLeast(0)
        val c = if (constraints.hasBoundedHeight) {
            constraints.copy(minHeight = constraints.minHeight + shift, maxHeight = constraints.maxHeight + shift)
        } else constraints
        val placeable = measurable.measure(c)
        layout(placeable.width, constraints.constrainHeight(placeable.height - shift)) {
            placeable.place(0, -shift)
        }
    }

/** 自己管采样层的页面（主界面各 tab、校园卡）：稳定的顶部留白，配合 [followTopBar] 补位移。 */
@Composable
fun rememberStableTopPadding(padding: PaddingValues): androidx.compose.runtime.State<Dp> {
    val stable = remember { mutableStateOf(Snapshot.withoutReadObservation { padding.calculateTopPadding() }) }
    LaunchedEffect(padding) {
        snapshotFlow { padding.calculateTopPadding() }.collect { if (it > stable.value) stable.value = it }
    }
    return stable
}

/** 内容按 [stableTop] 留白排版，实际顶栏（[padding]）矮多少就往上挪多少。只在布局阶段读。 */
fun Modifier.followTopBar(stableTop: () -> Dp, padding: PaddingValues): Modifier =
    shiftUpBy { stableTop() - padding.calculateTopPadding() }

/** 顶栏高度：[stable] 是见过的最大值，[current] 只在布局阶段读。 */
private class TopBarFollow(initial: Dp) {
    var stable by mutableStateOf(initial)
    var padding: PaddingValues? = null
    fun current(): Dp = padding?.calculateTopPadding() ?: stable
}

/** 顶栏跟随状态。 */
private val topBarFollows = mutableMapOf<LayerBackdrop, TopBarFollow>()

/**
 * 页面骨架之外的玻璃顶栏：COUI 大标题折叠顶栏（非 Android 回退 MIUIX 顶栏）、左上角返回。
 * 页面请用 [PageScaffold]；这里只剩插件浮层（`PluginOverlay`）在用，它跨模块所以仍是 public。
 * [scrollBehavior] 必须接到正文的滚动上（`Modifier.nestedScroll` 或交给 `AppPullToRefresh`），
 * 否则大标题收不起来。
 */
@Composable
fun GlassTopAppBar(
    title: String,
    glass: LayerBackdrop?,
    scrollBehavior: CouiTopBarScrollBehavior,
    onBack: () -> Unit,
    largeTitle: String = title,
    /** 大标题下面的一行小字，收起时淡出。 */
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomContent: @Composable () -> Unit = {},
    /** 见 `CouiPageTopAppBar` 的同名参数。 */
    titleTabs: (@Composable () -> Unit)? = null,
) {
    CouiPageTopAppBar(
        title = title,
        largeTitle = largeTitle,
        subtitle = subtitle,
        color = glassBarColor(glass),
        scrollBehavior = scrollBehavior,
        pageBackdrop = couiPageBackdropFor(glass),
        navigationIcon = { BackButton(onBack) },
        actions = actions,
        bottomContent = bottomContent,
        titleTabs = titleTabs,
    )
}

/** 顶栏底色：COUI 顶栏自己画背景，玻璃时透明；经典风格是纯白 / 纯黑（与所有兜底表面一致）。 */
@Composable
fun glassBarColor(backdrop: LayerBackdrop?): Color =
    // COUI 的折叠顶栏由 CouiTopAppBarSurface 自己铺底色渐隐，这里必须透明；
    // 经典风格（没有采样源）用兜底那套纯白 / 纯黑。
    if (backdrop != null) Color.Transparent
    else if (LocalIsDarkTheme.current) Color.Black else Color.White

/** 玻璃时内容容器不吃顶部 padding（铺到顶栏下面）；经典时原样返回。 */
@Composable
fun PaddingValues.withoutTop(backdrop: LayerBackdrop?): PaddingValues {
    if (backdrop == null) return this
    val dir = LocalLayoutDirection.current
    return PaddingValues(
        start = calculateStartPadding(dir),
        end = calculateEndPadding(dir),
        bottom = calculateBottomPadding(),
    )
}

/**
 * 玻璃时放进滚动内容的顶部留白（经典时为 0）。返回见过的最大顶栏高度而不是实时高度，
 * 免得顶栏折叠时整页每帧重组；差额由 [glassSource] 在布局阶段补。
 */
@Composable
fun PaddingValues.glassTop(backdrop: LayerBackdrop?): Dp {
    if (backdrop == null) return 0.dp
    val follow = remember(backdrop) {
        topBarFollows.getOrPut(backdrop) {
            TopBarFollow(Snapshot.withoutReadObservation { calculateTopPadding() })
        }
    }
    follow.padding = this
    LaunchedEffect(follow, this) {
        snapshotFlow { calculateTopPadding() }.collect { if (it > follow.stable) follow.stable = it }
    }
    DisposableEffect(backdrop) { onDispose { topBarFollows.remove(backdrop) } }
    return follow.stable
}
