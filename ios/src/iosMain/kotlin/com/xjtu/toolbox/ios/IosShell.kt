package com.xjtu.toolbox.ios

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.shell.ShellTab
import com.xjtu.toolbox.shell.ShellTabs
import com.xjtu.toolbox.shell.ShellTarget

private val profileTarget = ShellTarget.Custom("profile")

/** iOS 真能打开的路由（与 [IosPage] 的分支一一对应）。其余入口首页不画，从别处跳进来落到降级页。 */
internal val IOS_OPENABLE_ROUTE_IDS: Set<String> = listOf(
    AppRoute.Main, AppRoute.Schedule, AppRoute.JwappScore, AppRoute.Attendance, AppRoute.SchoolCourse,
    AppRoute.DegreeProgress, AppRoute.SchoolCalendar, AppRoute.Jiaocai, AppRoute.Lms(), AppRoute.CampusCard,
    AppRoute.Library, AppRoute.CampusBus, AppRoute.EmptyRoom, AppRoute.Tips, AppRoute.Settings, AppRoute.Accounts,
).map { it.id }.toSet()

/** 没有小岱格；能放进底栏的功能 = 这一端打得开的路由。 */
internal val IOS_BAR_RULES = BottomBarRules(openableRouteIds = IOS_OPENABLE_ROUTE_IDS, agentTab = false)

/** 没改过底栏时用的中间两格：默认的「学辅」iOS 还没有。 */
private val IOS_DEFAULT_BAR = BottomBarTabs.encode(listOf(AppRoute.Schedule, AppRoute.JwappScore))

internal fun iosTabs(bottomBar: String? = null, accountType: AccountType = AccountType.UNDERGRADUATE): ShellTabs =
    ShellTabs(
        BottomBarTabs.barIds(bottomBar ?: IOS_DEFAULT_BAR, accountType, IOS_BAR_RULES).mapNotNull(::shellTabOf),
    )

private fun shellTabOf(id: String): ShellTab? = when (id) {
    SettingsStore.TAB_HOME -> ShellTab(id, "首页", Icons.Filled.Home, ShellTarget.App(AppRoute.Main), iconSize = 24.dp)
    SettingsStore.TAB_COURSES -> ShellTab(id, "日程", Icons.Filled.CalendarMonth, ShellTarget.App(AppRoute.Schedule), iconSize = 23.dp)
    SettingsStore.TAB_PROFILE -> ShellTab(id, "我的", Icons.Filled.Person, profileTarget, iconSize = 27.dp)
    else -> appRouteOf(id)?.let { route ->
        ShellTab(id, BottomBarTabs.label(route), HomeIcons.of(route), ShellTarget.App(route), iconSize = 24.dp)
    }
}

internal sealed interface IosTarget {
    data class App(val route: AppRoute) : IosTarget
    data object Profile : IosTarget
}

internal fun IosTarget.toShell(): ShellTarget = when (this) {
    is IosTarget.App -> ShellTarget.App(route)
    IosTarget.Profile -> profileTarget
}

internal fun ShellTarget.toIos(): IosTarget? = when (this) {
    is ShellTarget.App -> IosTarget.App(route)
    profileTarget -> IosTarget.Profile
    else -> null
}

/** 设置里的「默认启动 Tab」→ 开场那一页；不在当前底栏上回首页。逻辑同桌面的 `desktopStartTarget`。 */
internal fun iosStartTarget(defaultTab: String, tabs: ShellTabs = iosTabs()): IosTarget {
    val legacy = appRouteOf(defaultTab.trim())?.let(BottomBarTabs::tabId)?.takeIf { it in tabs.ids }
    val raw = when {
        defaultTab in tabs.ids -> defaultTab
        legacy != null -> legacy
        else -> SettingsStore.normalizeDefaultTab(defaultTab)
    }
    val id = BottomBarTabs.defaultTab(raw, tabs.ids)
    return tabs.byId(id)?.target?.toIos() ?: IosTarget.App(AppRoute.Main)
}
