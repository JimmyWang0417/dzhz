package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 当前页顶栏的折叠行为，页内列表把**实际滚动位置**报给它（顶栏的按钮轮廓、折叠状态都按这个来）。
 * `AppPullToRefresh`、社区外壳这类包着列表的容器会提供；共用列表（AdaptiveCardGrid 等）自动读它。
 */
val LocalCouiScrollReporter = staticCompositionLocalOf<CouiTopBarScrollBehavior?> { null }

/**
 * 这一屏列表是不是当前看得见的那一页。横滑分栏里相邻页也在组合里，只有选中那页能报位置，
 * 否则停在顶部的邻页会把正在看的那页盖掉。`AppTabPager` 按页提供。
 */
val LocalScrollReportActive = compositionLocalOf { true }

/** 正文滚过这么多才算压到顶栏下面（按钮轮廓、折叠状态按它切）。 */
internal val ScrolledUnderThreshold = 24.dp

/** 把 [scrolled]（正文是否已压到顶栏下面）报给 [behavior]，值变了才报。拿得到像素的列表用 [ReportScrollOffset]。 */
@Composable
fun ReportScrollPosition(
    scrolled: () -> Boolean,
    behavior: CouiTopBarScrollBehavior? = LocalCouiScrollReporter.current,
) = ReportScroll(scrolled, behavior) { reportScrolled(it) }

/** 把正文滚过的像素报给 [behavior]；滚出第一项之后报 [Float.MAX_VALUE] 即可，到不了顶栏下面的正文报负数。 */
@Composable
fun ReportScrollOffset(
    offset: () -> Float,
    behavior: CouiTopBarScrollBehavior? = LocalCouiScrollReporter.current,
) = ReportScroll(offset, behavior) { reportScrollOffset(it) }

@Composable
private fun <T> ReportScroll(
    value: () -> T,
    behavior: CouiTopBarScrollBehavior?,
    /** 位置来自哪个滚动容器；顶栏替它接滚轮。 */
    source: ScrollableState? = null,
    report: CouiTopBarScrollBehavior.(T) -> Unit,
) {
    if (behavior == null) return
    val active = LocalScrollReportActive.current
    val latest by rememberUpdatedState(value)
    LaunchedEffect(behavior, active) {
        if (!active) return@LaunchedEffect
        snapshotFlow { latest() }.distinctUntilChanged().collect { behavior.report(it) }
    }
    // 这一屏不再是看得见的那页（切到别的分栏、换成加载中 / 空白）：撤掉上报，顶栏背景随之收起。
    // onDispose 在组合提交时同步执行，早于接手那一页的上报协程，所以接手的列表报的位置一定后到、以它为准。
    if (active) {
        DisposableEffect(behavior) {
            behavior.reporterAttached(true)
            onDispose { behavior.reporterAttached(false) }
        }
        if (source != null) DisposableEffect(behavior, source) {
            behavior.wheelTarget = source
            onDispose { if (behavior.wheelTarget === source) behavior.wheelTarget = null }
        }
    }
}

@Composable
fun ReportScrollPosition(state: LazyListState, behavior: CouiTopBarScrollBehavior? = LocalCouiScrollReporter.current) {
    ReportScroll({ if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat() }, behavior, state) { reportScrollOffset(it) }
}

@Composable
fun ReportScrollPosition(state: LazyGridState, behavior: CouiTopBarScrollBehavior? = LocalCouiScrollReporter.current) {
    ReportScroll({ if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat() }, behavior, state) { reportScrollOffset(it) }
}

@Composable
fun ReportScrollPosition(state: LazyStaggeredGridState, behavior: CouiTopBarScrollBehavior? = LocalCouiScrollReporter.current) {
    ReportScroll({ if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat() }, behavior, state) { reportScrollOffset(it) }
}

@Composable
fun ReportScrollPosition(state: ScrollState, behavior: CouiTopBarScrollBehavior? = LocalCouiScrollReporter.current) {
    ReportScroll({ state.value.toFloat() }, behavior, state) { reportScrollOffset(it) }
}

/** 页面正文用的滚动状态，位置顺手报给顶栏 [behavior]；等价于 `rememberScrollState()` + [ReportScrollPosition]。 */
@Composable
fun rememberReportedScrollState(behavior: CouiTopBarScrollBehavior? = LocalCouiScrollReporter.current): ScrollState =
    androidx.compose.foundation.rememberScrollState().also { ReportScrollPosition(it, behavior) }

/** 同 [rememberReportedScrollState]，给 `LazyColumn` 用。 */
@Composable
fun rememberReportedLazyListState(behavior: CouiTopBarScrollBehavior? = LocalCouiScrollReporter.current): LazyListState =
    androidx.compose.foundation.lazy.rememberLazyListState().also { ReportScrollPosition(it, behavior) }

/** 同 [rememberReportedScrollState]，给 `LazyVerticalGrid` 用。 */
@Composable
fun rememberReportedLazyGridState(behavior: CouiTopBarScrollBehavior? = LocalCouiScrollReporter.current): LazyGridState =
    androidx.compose.foundation.lazy.grid.rememberLazyGridState().also { ReportScrollPosition(it, behavior) }

/**
 * 把 `verticalScroll` 的滚动量转给折叠顶栏，**只在内容真的能滚时才转**。
 *
 * 内容不足一屏时 [ScrollState.maxValue] 是 0，此时上拉/下拉只是回弹；
 * 直接把 `nestedScrollConnection` 挂上去，大标题会跟着回弹缩起来——页面上明明滚不动。
 */
@Composable
fun Modifier.reportScrollToTopBar(
    state: ScrollState,
    behavior: CouiTopBarScrollBehavior?,
): Modifier {
    if (behavior == null) return this
    // 在 PageScaffold 里：骨架已经接了同一份折叠行为，而且嵌套滚动里外层先收到事件，
    // 这里再挂一份拦不住它。改为向骨架登记，由骨架那一份按「正文能不能滚」放行
    val gate = LocalTopBarScrollGate.current
    if (gate != null) {
        DisposableEffect(gate, state) {
            gate.guards += state
            behavior.wheelTarget = state
            onDispose {
                gate.guards -= state
                if (behavior.wheelTarget === state) behavior.wheelTarget = null
            }
        }
        return this
    }
    val connection = remember(state, behavior) { behavior.nestedScrollConnection.gated { state.maxValue > 0 } }
    return this.nestedScroll(connection)
}

/**
 * 页面骨架上那一份折叠连接的闸：页面经 [reportScrollToTopBar] 登记的滚动状态都能滚时才放行。
 * 没人登记就一直放行（列表页靠 `rememberReported*` 报位置，不登记）。
 */
@Stable
class TopBarScrollGate {
    internal var guards by mutableStateOf(emptyList<ScrollState>())
    fun allows(): Boolean = guards.all { it.maxValue > 0 }

    // 正文里的下拉刷新已把这一段滚动 / 这一次惯性转给顶栏（它在里层、先收到）时置位，
    // 骨架那份收到同一次事件就跳过，否则 COUI 顶栏会把同一段滚动计两次
    internal var scrollForwarded = false
    internal var flingForwarded = false

    /** 骨架挂在正文外层的那份连接：按 [allows] 放行，并跳过里层已经转过的事件。 */
    internal fun wrap(inner: NestedScrollConnection): NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (allows()) inner.onPreScroll(available, source) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (scrollForwarded) { scrollForwarded = false; return Offset.Zero }
            return if (allows()) inner.onPostScroll(consumed, available, source) else Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity =
            if (allows()) inner.onPreFling(available) else Velocity.Zero

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (flingForwarded) { flingForwarded = false; return Velocity.Zero }
            return if (allows()) inner.onPostFling(consumed, available) else Velocity.Zero
        }
    }
}

/** [PageScaffold] 给正文提供的闸；不在骨架里为 null。 */
val LocalTopBarScrollGate = staticCompositionLocalOf<TopBarScrollGate?> { null }

/** 只在 [allowed] 为真时把滚动转给这一份连接。 */
fun NestedScrollConnection.gated(allowed: () -> Boolean): NestedScrollConnection {
    val inner = this
    return object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (allowed()) inner.onPreScroll(available, source) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (allowed()) inner.onPostScroll(consumed, available, source) else Offset.Zero

        override suspend fun onPreFling(available: Velocity): Velocity =
            if (allowed()) inner.onPreFling(available) else Velocity.Zero

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
            if (allowed()) inner.onPostFling(consumed, available) else Velocity.Zero
    }
}
