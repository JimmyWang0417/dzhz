package com.xjtu.toolbox.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.ui.components.AppPullToRefresh

/**
 * 首页滚动内容外面那层下拉刷新（#950），两套布局共用。只包滚动的那一列，壁纸、顶栏不跟着往下拉。
 * 顶栏的折叠仍由那一列自己的 nestedScroll 接，这里不再转一份给顶栏（[AppPullToRefresh] 的 scrollBehavior 留空）。
 */
@Composable
internal fun HomePullRefresh(host: HomeHost, topPadding: Dp, content: @Composable () -> Unit) {
    if (!host.canPullRefresh) return content()
    AppPullToRefresh(
        isRefreshing = host.pullRefreshing,
        onRefresh = host::onPullRefresh,
        topPadding = topPadding,
        modifier = Modifier.fillMaxSize(),
        content = content,
    )
}
