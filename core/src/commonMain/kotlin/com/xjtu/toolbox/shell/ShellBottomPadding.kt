package com.xjtu.toolbox.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.glass.LocalTabBottomPadding

/** 自己会按 [LocalTabBottomPadding] 让开底栏的页：能放进底栏的那些，加上设置、账号、小贴士。 */
private val AwareRoutes: Set<AppRoute> by lazy {
    AccountType.entries.flatMap { type -> BottomBarTabs.candidates(type).map { it.route } }.toSet() +
        setOf(AppRoute.Settings, AppRoute.Accounts, AppRoute.Tips)
}

/** 底部留白是当参数收的页，这里不再管，不然会让两遍。 */
private val ParameterRoutes: Set<AppRoute> = setOf(AppRoute.Main, AppRoute.Schedule, AppRoute.Agent, AppRoute.Zyxf)

/**
 * 让 [route] 这一页让开浮着的玻璃底栏。安卓压栈打开的页上没有底栏，桌面和网页的底栏每一页都在，所以每页都要过这里。
 *
 * 会自己让的页，内容照样从底栏底下滚过；其余的（小游戏、阅读器、付款码……）没考虑过底栏，整页停在底栏上沿。
 */
@Composable
fun ShellPageInsets.ProvideBottomPadding(route: AppRoute?, content: @Composable () -> Unit) {
    if (route in ParameterRoutes) {
        content()
    } else if (route in AwareRoutes) {
        CompositionLocalProvider(
            LocalTabBottomPadding provides if (bottomBarReserve > 0.dp) bottomBarReserve + 12.dp else 0.dp,
            content = content,
        )
    } else {
        Box(Modifier.fillMaxSize().padding(bottom = bottomBarReserve)) { content() }
    }
}
