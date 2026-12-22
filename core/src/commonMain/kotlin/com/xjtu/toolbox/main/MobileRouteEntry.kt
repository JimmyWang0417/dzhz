package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.nav.mobileRouteGate
import com.xjtu.toolbox.shell.mobileRouteTabPadding
import com.xjtu.toolbox.ui.glass.LocalTabBottomPadding
import com.xjtu.toolbox.ui.glass.LocalTabRoot
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.demo.isAvailableInDemo
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.MobileRoutePolicy
import com.xjtu.toolbox.termreport.AppUsage

val mobileRoutePolicy = MobileRoutePolicy(AppRoute::isAvailableInDemo, DEMO_UNAVAILABLE)

/** 一镜到底的独立页也会直接调用。学期总结不记录网址、帖子号等参数。 */
fun recordMobileOpen(route: AppRoute) {
    if (route.id.none { it == '?' || it == '/' }) AppUsage.add("open:" + route.id)
}

/** Pinned tabs own the gate. Native tabs and nested tab entries must not start a second login. */
@Composable
fun MobileRouteContent(
    route: AppRoute?,
    demo: Boolean,
    nativeTab: Boolean,
    pinnedBottomReserve: Dp? = null,
    session: () -> MobileLoginSession,
    online: () -> Boolean?,
    onBack: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val pinnedTab = pinnedBottomReserve != null
    val gate = remember(route, demo, nativeTab, pinnedTab) {
        route?.mobileRouteGate(demo, nativeTab, pinnedTab)
    }
    val body: @Composable () -> Unit = {
        if (gate == null) content() else {
            val login = session()
            SharedLoginGate(
                gate.type, gate.title, gate.showsContent(login.hasCredentials(), online),
                login, onBack = if (pinnedTab) null else onBack, content = content,
            )
        }
    }
    if (pinnedBottomReserve == null) {
        body()
        return
    }
    // 自带顶栏的子页自己让出状态栏。横向安全区和导航条已由外壳处理。
    val handled = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Horizontal)
        .union(WindowInsets.navigationBars)
    Box(Modifier.fillMaxSize().consumeWindowInsets(handled)) {
        CompositionLocalProvider(
            LocalTabRoot provides true,
            LocalTabBottomPadding provides mobileRouteTabPadding(pinnedBottomReserve),
            content = body,
        )
    }
}

/** 所有入口先过相同的策略，再选择底栏、弹层或详情。内嵌浏览器可只在栈中保留无票据的标记。 */
fun com.xjtu.toolbox.nav.AppNavigator.openMobileRoute(
    tabs: MainTabState,
    route: AppRoute,
    demo: Boolean,
    demoActive: Boolean,
    isOnline: () -> Boolean?,
    hasCredentials: () -> Boolean,
    recordSiteUse: (com.xjtu.toolbox.auth.LoginType) -> Unit,
    notify: (String) -> Unit,
    showPayment: () -> Unit,
    asPage: Boolean = false,
    intercept: (AppRoute) -> Boolean = { false },
    search: MobileHomeSearch? = null,
    onLanding: () -> Unit = {},
    scannedSeat: com.xjtu.toolbox.library.LibraryFocus.Request? = null,
    browser: ((AppRoute.Browser, Boolean) -> Unit)? = null,
    dexUnavailable: (() -> Unit)? = null,
) {
    search?.keyboard?.hide()
    mobileRoutePolicy.open(
        route, demo, demoActive, isOnline, hasCredentials, ::recordMobileOpen, recordSiteUse,
        ::recordLanded, notify, intercept,
    ) { destination ->
        when {
            destination is AppRoute.Browser && browser != null ->
                browser(destination, destination == com.xjtu.toolbox.home.AppServices.XJTU_LINKS)
            (destination is AppRoute.Plugin || destination is AppRoute.PluginTools) && dexUnavailable != null ->
                dexUnavailable()
            else -> {
                if (search != null && !asPage && destination != AppRoute.Main && tabs.bar.any { it.route == destination }) {
                    search.expanded = false
                }
                onLanding()
                land(tabs, destination, asPage, showPayment)
                if (destination == AppRoute.Library && scannedSeat != null) {
                    seatRequests.publish(scannedSeat)
                    if (current == AppRoute.Main) tabs.onSelectedTabExit = seatRequests::clear
                }
            }
        }
    }
}
