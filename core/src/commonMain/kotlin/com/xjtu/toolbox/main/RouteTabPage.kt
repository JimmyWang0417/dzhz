package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.MobilePageHost
import com.xjtu.toolbox.nav.mobileRouteGate
import com.xjtu.toolbox.shell.ShellPageInsets
import com.xjtu.toolbox.ui.glass.LocalTabBottomPadding
import com.xjtu.toolbox.ui.glass.LocalTabRoot

/**
 * 子页挂到底栏上。子页原本是全屏页：顶栏自带状态栏留白、底部自己让导航条。
 * 底栏占位交给页面的滚动内容，页面继续铺到玻璃底栏下；已由壳处理的 inset 标成已消费。
 * 顶部：壳不画主顶栏、
 * 也不给这一格做跟随位移（`ShellTab.drawsOwnTopBar`），两种风格下页面都从屏幕顶边画起、自己让状态栏。
 *
 * 要登录站点的页先过 [LoginGate]（和压栈的页面同一份门禁）。
 */
@Composable
fun RouteTabPage(
    route: AppRoute,
    insets: ShellPageInsets,
    host: MobilePageHost,
    content: @Composable () -> Unit,
) {
    // 壳的内容区垫了横向 inset；顶部不垫（页面铺到状态栏下，由自己的顶栏让开）；
    // 底部由底栏或 bottomBarReserve 盖住
    val handled = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Horizontal)
        .union(WindowInsets.navigationBars)
    Box(
        Modifier
            .fillMaxSize()
            .consumeWindowInsets(handled),
    ) {
        CompositionLocalProvider(
            LocalTabRoot provides true,
            LocalTabBottomPadding provides if (insets.bottomBarReserve > 0.dp) insets.bottomBarReserve + 12.dp else 0.dp,
        ) {
            val gate = route.mobileRouteGate(host.isDemo, nativeTab = false, pinnedTab = true)
            if (gate == null) content() else LoginGate(
                type = gate.type,
                title = gate.title,
                cached = gate.showsContent(host.login.hasCredentials, host::isOnline),
                loginState = host.login,
                content = content,
            )
        }
    }
}
