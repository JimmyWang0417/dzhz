package com.xjtu.toolbox.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.webvpn.WebVpnUtil

@Composable
internal fun GlobalSearchBody(
    query: String,
    onQueryChange: (String) -> Unit,
    accountType: AccountType,
    onNavigate: (AppRoute) -> Unit,
    onAskAgent: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenWithWebVpn: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** 顶栏占掉的高度：结果从它下面开始排，滚动时能滑到顶栏的模糊下面。 */
    topPadding: Dp = 0.dp,
    /** 目录之外的附加入口（插件公开页），由宿主给；不接就只搜内置功能。 */
    extraServices: List<AppService> = emptyList(),
) {
    ServiceSearchContent(
        query = query,
        onQueryChange = onQueryChange,
        onRoute = onNavigate,
        modifier = modifier,
        topPadding = topPadding,
        accountType = accountType,
        extraServices = extraServices,
        onAskAgent = onAskAgent,
        onOpenUrl = onOpenUrl,
        onOpenWithWebVpn = { url -> onOpenWithWebVpn(WebVpnUtil.toVpnUrl(url)) },
    )
}
