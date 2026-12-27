package com.xjtu.toolbox.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.RefreshState
import io.github.dzhz.ui.feedback.rememberRefreshState

/** 首页的刷新：下拉和顶栏给同一份，拉得久了圆钮先收起，头像接着转。不能刷新的端是 null。 */
@Composable
internal fun rememberHomeRefresh(host: HomeHost): RefreshState? =
    if (host.canPullRefresh) rememberRefreshState(host.pullRefreshing, host::onPullRefresh) else null

/**
 * 首页滚动内容外面那层下拉刷新（#950），两套布局共用。只推滚动的那一列：壁纸、顶栏里的问好和按钮不动，头图跟着放大补上空出来的一截。
 * 顶栏的折叠仍由那一列自己的 nestedScroll 接，这里不再转一份给顶栏（[DropRefresh] 的 scrollBehavior 留空）。
 */
@Composable
internal fun HomePullRefresh(refresh: RefreshState?, head: HomeHeadState, contentTop: Dp, bar: Dp, content: @Composable () -> Unit) {
    if (refresh == null) return content()
    val greeting = with(LocalDensity.current) { head.greetingPx.toDp() }
    DropRefresh(
        refresh,
        Modifier.fillMaxSize(),
        // 圈从问好下面出来，不压在字上
        topPadding = contentTop + maxOf(bar, greeting),
        // 圈转在头图上，跟头部的字色
        color = head.head.muted,
        content = content,
    )
}
