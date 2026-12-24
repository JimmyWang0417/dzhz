package com.xjtu.toolbox.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.ui.components.AppPullToRefresh

/**
 * 首页滚动内容外面那层下拉刷新（#950），两套布局共用。只推滚动的那一列：壁纸、顶栏里的问好和按钮不动，头图跟着放大补上空出来的一截（见 [HeadStage]）。
 * 顶栏的折叠仍由那一列自己的 nestedScroll 接，这里不再转一份给顶栏（[AppPullToRefresh] 的 scrollBehavior 留空）。
 */
@Composable
internal fun HomePullRefresh(host: HomeHost, head: HomeHeadState, contentTop: Dp, bar: Dp, content: @Composable () -> Unit) {
    if (!host.canPullRefresh) return content()
    val greeting = with(LocalDensity.current) { head.stage.greetingPx.toDp() }
    AppPullToRefresh(
        isRefreshing = host.pullRefreshing,
        onRefresh = host::onPullRefresh,
        // 圈从问好下面出来，不压在字上
        topPadding = contentTop + maxOf(bar, greeting),
        modifier = Modifier.fillMaxSize(),
        // 圈转在头图上，跟头部的字色
        indicatorColor = head.look.muted,
    ) {
        Box(Modifier.fillMaxSize().then(head.stage.pulledModifier)) { content() }
    }
}
