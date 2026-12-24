package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.ui.input.HorizontalArrowKeys
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

/**
 * 和 [AppSegmentedTabs] 配套的内容区：左右滑动切栏，点标签时翻页器跟着动画过去。
 *
 * 标签行和内容区共用同一个 [selectedTabIndex]，由调用方持有——这样标签行、翻页器、
 * 页面里按栏懒加载的逻辑（「第一次翻到这一栏才去拉数据」）看的都是同一个数，
 * 不会出现手指滑过去了、标签还停在上一格的情况。
 *
 * 双向同步照搬日程页切周翻页器的写法（`ScheduleScreen` 的 `ScheduleTabContent`）：
 * - 选中项变了就动画翻过去，翻到一半再变也跟着改道；
 * - 手指滑动定下目标页就回调；按标签翻页引起的变化不回调。
 *
 * 指针档下 ← / → 切到相邻栏，条件和横滑一致；到头了不拦，按键继续往外传。
 *
 * 顶栏采样（`glassSource`）要挂在翻页器外面：一个采样源只能挂一个节点，不能每页各挂一次。
 *
 * **哪些页面不该用它**：标签是筛选器（校区、楼层、难度）而不是页面的，以及页面里
 * 每一栏都有自己的横向拖动（棋盘、座位图），或者无需横滑切栏。
 *
 * @param swipeEnabled 关掉以后只能点标签切栏，翻页器不响应横滑。
 * @param swipeDisabledPage 停在这一栏时不响应横滑，让这一栏自己处理手势。
 * @param keepNeighbors 相邻的栏一直留在组合里：切走再回来不重建，适合内容重、切换会闪的页。
 */
@Composable
fun AppTabPager(
    pageCount: Int,
    selectedTabIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    swipeEnabled: Boolean = true,
    swipeDisabledPage: Int? = null,
    keepNeighbors: Boolean = false,
    content: @Composable (page: Int) -> Unit,
) {
    val lastPage = (pageCount - 1).coerceAtLeast(0)
    val pagerState = rememberPagerState(
        initialPage = selectedTabIndex.coerceIn(0, lastPage),
        pageCount = { pageCount },
    )
    // 回调可能每次重组都是新的 lambda，用 rememberUpdatedState 让下面两个长期收集的协程
    // 始终读到最新的值，又不必因为它变了就重启收集。
    val onSelected by rememberUpdatedState(onTabSelected)
    val selected by rememberUpdatedState(selectedTabIndex)
    /** 正在按标签翻页：期间的 targetPage 是动画造成的，不回写选中项。 */
    val following = remember { mutableStateOf(false) }
    /** 两边最近一次对上的页。按标签翻完后的 targetPage 就是它，不回写，免得盖掉刚点的下一次。 */
    val synced = remember { mutableIntStateOf(selectedTabIndex.coerceIn(0, lastPage)) }

    // 选中项 → 翻页器。翻到一半又点了别的标签时，collectLatest 取消上一段动画，直接翻新的
    LaunchedEffect(pagerState, lastPage) {
        snapshotFlow { selected.coerceIn(0, lastPage) }.collectLatest { target ->
            synced.intValue = target
            val stopped = !pagerState.isScrollInProgress && pagerState.currentPageOffsetFraction != 0f
            // 手指滑过来的：翻页器已经在往这一页去，不插手
            if (pagerState.targetPage == target && !stopped) {
                following.value = false
                return@collectLatest
            }
            following.value = true
            try {
                pagerState.animateScrollToPage(target)
            } finally {
                // 被新的点击顶掉时保持为 true，直到那一段翻完，中途的 targetPage 才不会写回去
                if (selected.coerceIn(0, lastPage) == target) following.value = false
            }
        }
    }

    // 翻页器 → 选中项：跟 targetPage，而不是 settledPage。
    // settledPage 要等翻页动画完全停稳才变，惯性滑动时上面的标签行总是慢半拍，
    // 页面都滑过去了指示条才开始动。targetPage 在松手、翻页器定下目标页的那一刻就变
    // （拖动途中过半时也会变），标签和页面同时启动。
    LaunchedEffect(pagerState) {
        snapshotFlow { if (following.value) null else pagerState.targetPage }
            .filterNotNull()
            .collect { page ->
                if (page != synced.intValue) {
                    synced.intValue = page
                    onSelected(page)
                }
            }
    }

    val canSwipe = swipeEnabled && pagerState.settledPage != swipeDisabledPage
    HorizontalArrowKeys(enabled = canSwipe) { step ->
        val target = selected + step
        (target in 0..lastPage).also { if (it) onSelected(target) }
    }

    HorizontalPager(
        state = pagerState,
        modifier = modifier,
        beyondViewportPageCount = if (keepNeighbors) 1 else 0,
        userScrollEnabled = canSwipe,
        // 按下标做 key：各栏的 rememberSaveable（列表滚动位置等）跟着页走，切走再切回来还在。
        key = { it },
    ) { page ->
        // 只有选中的那页向顶栏报滚动位置（相邻页也在组合里，见 LocalScrollReportActive）
        androidx.compose.runtime.CompositionLocalProvider(
            com.xjtu.toolbox.ui.glass.LocalScrollReportActive provides (pagerState.targetPage == page),
        ) { content(page) }
    }
}
