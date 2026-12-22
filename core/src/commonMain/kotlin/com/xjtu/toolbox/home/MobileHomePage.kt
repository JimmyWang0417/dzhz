package com.xjtu.toolbox.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.main.HomeTopActions
import com.xjtu.toolbox.main.MobileHomeSearch
import com.xjtu.toolbox.main.MobileSearchButton
import com.xjtu.toolbox.main.MobileSearchField
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.ZoomOrigin
import com.xjtu.toolbox.settings.HomeSettingsSheet

/** 手机首页只有一个装配点。搜索进入详情时保留输入，返回时恢复结果列表。 */
@Composable
fun MobileHomePage(
    host: HomeHost,
    settings: MutableState<Boolean>,
    search: MobileHomeSearch,
    accountType: AccountType,
    extraBottomPadding: Dp,
    contentTopPadding: Dp,
    contentTopShift: () -> Dp,
    onRoute: (AppRoute) -> Unit,
    canOpenInbox: () -> Boolean = { true },
    onAskAgent: (String) -> Unit,
    onOpenWithWebVpn: (String) -> Unit,
    onOpenUrl: (String) -> Unit = { onRoute(AppRoute.Browser(it)) },
    showInboxBadge: Boolean = true,
    extraServices: @Composable () -> List<AppService> = { host.extraServices },
    searchField: @Composable () -> Unit = { MobileSearchField(search) },
    searchButton: @Composable () -> Unit = { MobileSearchButton(search) },
    searchProgress: (() -> Float)? = null,
) {
    HomeSettingsSheet(settings.value, onDismiss = { settings.value = false }, showTips = true)
    HomeScreen(
        host = host,
        scrollBehavior = null,
        extraBottomPadding = extraBottomPadding,
        contentTopPadding = contentTopPadding,
        contentTopShift = contentTopShift,
        topBarSearch = searchField,
        searching = search.expanded,
        topActions = {
            val progress = searchProgress ?: run {
                val animated by animateFloatAsState(if (search.expanded) 1f else 0f, label = "homeSearch")
                val readProgress: () -> Float = { animated }
                readProgress
            }
            HomeTopActions(
                onInbox = { origin ->
                    if (canOpenInbox()) origin.openSeamless(AppRoute.Inbox) { onRoute(AppRoute.Inbox) }
                },
                progress = progress, searchButton = searchButton,
                searching = search.expanded, showInboxBadge = showInboxBadge,
            )
        },
        searchContent = { inset ->
            ServiceSearchContent(
                query = search.query,
                onQueryChange = { search.query = it },
                topPadding = inset,
                accountType = accountType,
                extraServices = extraServices(),
                modifier = Modifier.fillMaxSize(),
                onRoute = { route ->
                    search.keyboard?.hide()
                    onRoute(route)
                },
                onAskAgent = { prompt ->
                    search.expanded = false
                    onAskAgent(prompt)
                },
                onOpenUrl = { url ->
                    search.keyboard?.hide()
                    onOpenUrl(url)
                },
                onOpenWithWebVpn = { url ->
                    search.keyboard?.hide()
                    onOpenWithWebVpn(url)
                },
            )
        },
    )
}
