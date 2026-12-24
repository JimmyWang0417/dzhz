package com.xjtu.toolbox.ui.components

import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Icon
import com.xjtu.toolbox.ui.input.isRefreshKey
import com.xjtu.toolbox.ui.input.AppShortcut
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.PullToRefreshDefaults
import top.yukonga.miuix.kmp.basic.PullToRefreshState
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.TopAppBarState
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState

/**
 * miuix 下拉刷新，带中文提示。[scrollBehavior] 是本页 COUI 顶栏的折叠行为：
 * 下拉要先把顶栏展开到底，展开完才算下拉。[topPadding] 是指示器让出的顶栏高度。
 *
 * [isRefreshing] 是数据还在不在拉，**不直接交给 miuix**：miuix 刷新圈停着的整段时间里会吃掉
 * 全部滚动，拉得久的页面（首页要把各服务挨个拉一遍）就一直滑不动（#1055）。所以刷新圈最多停
 * [REFRESH_HOLD_MS] 就收起，数据在后台接着拉，收起时还没拉完提示「在后台刷新」。
 * 指针档下另有 F5 / Ctrl+R 和顶栏的刷新按钮（见 [LocalPageRefresh]），走的是同一次 [onRefresh]。
 *
 * [indicateBackgroundLoad] = false：不是下拉引起的加载（打开页面、切回前台）不弹刷新圈。
 */
@Composable
fun AppPullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    scrollBehavior: CouiTopBarScrollBehavior? = null,
    topPadding: Dp = 0.dp,
    state: PullToRefreshState = rememberPullToRefreshState(),
    indicateBackgroundLoad: Boolean = true,
    /** 刷新圈和提示字的颜色；不给用默认的灰（首页的圈转在头图上，要跟头图的字色）。 */
    indicatorColor: Color = Color.Unspecified,
    content: @Composable () -> Unit,
) {
    val loading by rememberUpdatedState(isRefreshing)
    // 交给 miuix 的那份：只管刷新圈停不停，和数据拉没拉完分开
    var spinning by remember { mutableStateOf(false) }
    var spinSeq by remember { mutableIntStateOf(0) }
    LaunchedEffect(isRefreshing, indicateBackgroundLoad) {
        if (isRefreshing && indicateBackgroundLoad && !spinning) {
            spinning = true
            spinSeq++
        }
    }
    LaunchedEffect(spinSeq) {
        if (spinSeq == 0) return@LaunchedEffect
        // 拉完了就跟着收；拉得久的到点先收，滚动交还给列表。按帧时钟计时，和刷新圈的动画同一个钟
        var sawLoading = loading
        val start = withFrameMillis { it }
        while (withFrameMillis { it } - start < REFRESH_HOLD_MS) {
            if (loading) sawLoading = true else if (sawLoading) break
        }
        spinning = false
    }
    val onPulled: () -> Unit = {
        // 已经在拉（被动加载没弹圈时用户又下拉）就并进这一轮，不重复发请求
        if (!loading) onRefresh()
        spinning = true
        spinSeq++
    }
    AppShortcut { event -> event.isRefreshKey.also { if (it) onPulled() } }
    ProvidePageRefreshAction(onPulled)
    val gate = com.xjtu.toolbox.ui.glass.LocalTopBarScrollGate.current
    val bridge = scrollBehavior?.let { rememberMiuixBridge(it, gate) }
    if (scrollBehavior != null) {
        androidx.compose.runtime.DisposableEffect(scrollBehavior, state) {
            scrollBehavior.holdCollapse(state) { state.dragOffset > 0f }
            onDispose { scrollBehavior.holdCollapse(state, null) }
        }
    }
    PullToRefresh(
        isRefreshing = spinning,
        onRefresh = onPulled,
        modifier = modifier,
        pullToRefreshState = state,
        contentPadding = PaddingValues(top = topPadding),
        topAppBarScrollBehavior = bridge,
        color = indicatorColor.takeOrElse { PullToRefreshDefaults.color },
        refreshTexts = if (isRefreshing) BackgroundRefreshTexts else RefreshTexts,
        refreshTextStyle = PullToRefreshDefaults.refreshTextStyle
            .let { if (indicatorColor.isSpecified) it.copy(color = indicatorColor) else it },
    ) {
        // 里面的列表据此把实际滚动位置报给顶栏（见 LocalCouiScrollReporter）；未传 scrollBehavior 时保留外层骨架的 reporter
        val parentReporter = com.xjtu.toolbox.ui.glass.LocalCouiScrollReporter.current
        androidx.compose.runtime.CompositionLocalProvider(
            com.xjtu.toolbox.ui.glass.LocalCouiScrollReporter provides (scrollBehavior ?: parentReporter),
            content = content,
        )
    }
}

/**
 * 本页能不能刷新、怎么刷新：[AppPullToRefresh] 填进来，[com.xjtu.toolbox.ui.glass.PageScaffold] 据此在顶栏右侧放刷新按钮。
 * 只在指针档提供，触屏档恒为 null。
 */
@Stable
class PageRefresh {
    private val actions = mutableStateListOf<() -> Unit>()

    /** 最后登记的那一块（翻页器里只有选中的页会登记）。 */
    val action: (() -> Unit)? get() = actions.lastOrNull()

    internal fun add(action: () -> Unit) {
        actions += action
    }

    internal fun remove(action: () -> Unit) {
        actions -= action
    }
}

val LocalPageRefresh = staticCompositionLocalOf<PageRefresh?> { null }

@Composable
private fun ProvidePageRefreshAction(onRefresh: () -> Unit) {
    val slot = LocalPageRefresh.current ?: return
    if (!com.xjtu.toolbox.ui.glass.LocalScrollReportActive.current) return
    val current by rememberUpdatedState(onRefresh)
    DisposableEffect(slot) {
        val action = { current() }
        slot.add(action)
        onDispose { slot.remove(action) }
    }
}

/** 顶栏上的刷新按钮，键鼠操作时代替下拉。 */
@Composable
fun RefreshActionButton(onRefresh: () -> Unit) {
    com.xjtu.toolbox.ui.glass.CouiToolbarActionButton(onClick = onRefresh) {
        Icon(
            Icons.Default.Refresh,
            contentDescription = "刷新",
            tint = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * miuix `PullToRefresh` 不读顶栏状态，只调用 behavior 的 `nestedScrollConnection`：
 * 下拉时先交给它（展开顶栏），剩下的才算下拉。所以把 COUI 的连接交给它，state 只是占位。
 * 在 [com.xjtu.toolbox.ui.glass.PageScaffold] 里时，转过的事件记到 [gate] 上，骨架外层那份就不再转第二次。
 */
@Composable
private fun rememberMiuixBridge(
    coui: CouiTopBarScrollBehavior,
    gate: com.xjtu.toolbox.ui.glass.TopBarScrollGate?,
): ScrollBehavior = remember(coui, gate) {
    val connection = if (gate == null) coui.nestedScrollConnection else object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            coui.nestedScrollConnection.onPreScroll(available, source)

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            gate.scrollForwarded = true
            return coui.nestedScrollConnection.onPostScroll(consumed, available, source)
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            gate.flingForwarded = true
            return coui.nestedScrollConnection.onPostFling(consumed, available)
        }
    }
    object : ScrollBehavior {
        override val state = TopAppBarState(-1f, 0f, 0f)
        override val isPinned: Boolean get() = false
        override val snapAnimationSpec = spring<Float>()
        override val flingAnimationSpec = exponentialDecay<Float>()
        override val nestedScrollConnection: NestedScrollConnection = connection
    }
}

/** 刷新圈最多停这么久（毫秒，从转到位算起），过后收起、滚动交还给列表，数据在后台接着拉。 */
const val REFRESH_HOLD_MS = 600L

// miuix 默认是英文；顺序固定：下拉中、可松手、刷新中、刷新完成
private val RefreshTexts = listOf("下拉刷新", "松手刷新", "正在刷新…", "都是最新的了")

// 刷新圈收起时数据还没拉完：最后一句不能说「都是最新的了」
private val BackgroundRefreshTexts = RefreshTexts.dropLast(1) + "在后台刷新"
