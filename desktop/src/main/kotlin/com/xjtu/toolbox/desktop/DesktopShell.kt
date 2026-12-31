package com.xjtu.toolbox.desktop

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellTab
import com.xjtu.toolbox.shell.ShellTabs
import com.xjtu.toolbox.shell.ShellTarget

private val profileTarget = ShellTarget.Custom("profile")

/**
 * 底栏的约束：能放的功能 = 这一端打得开的路由；
 * 没有悬浮球，小岱固定占一格。
 */
internal val DESKTOP_BAR_RULES = BottomBarRules(
    openableRouteIds = DESKTOP_OPENABLE_ROUTE_IDS,
    agentTab = true,
)

/** 按设置里存的底栏（[bottomBar]，null = 没改过）排出这一端的格子。 */
internal fun desktopTabs(
    bottomBar: String? = null,
    accountType: AccountType = AccountType.UNDERGRADUATE,
    agentEnabled: Boolean = true,
): ShellTabs = ShellTabs(
    BottomBarTabs.barIds(bottomBar, accountType, DESKTOP_BAR_RULES)
        .mapNotNull(::shellTabOf)
        .filter { agentEnabled || it.target != ShellTarget.App(AppRoute.Agent) },
)

/** 格子 id → 这一格；认不得（路由已不存在）返回 null。 */
private fun shellTabOf(id: String): ShellTab? {
    val strings = DesktopStrings.current
    return when (id) {
        SettingsStore.TAB_HOME -> ShellTab(id, strings.tabHome, Icons.Filled.Home, ShellTarget.App(AppRoute.Main), iconSize = 24.dp)
        SettingsStore.TAB_COURSES -> ShellTab(id, strings.tabCourses, Icons.Filled.CalendarMonth, ShellTarget.App(AppRoute.Schedule), iconSize = 23.dp)
        SettingsStore.TAB_PIDAI -> ShellTab(id, strings.tabPidai, Icons.Filled.SmartToy, ShellTarget.App(AppRoute.Agent), iconSize = 27.dp)
        SettingsStore.TAB_TOOLS -> ShellTab(id, strings.tabTools, Icons.AutoMirrored.Filled.MenuBook, ShellTarget.App(AppRoute.Zyxf), iconSize = 22.dp)
        SettingsStore.TAB_PROFILE -> ShellTab(id, strings.tabProfile, Icons.Filled.Person, profileTarget, iconSize = 27.dp)
        else -> appRouteOf(id)?.let { route ->
            ShellTab(id, BottomBarTabs.label(route), HomeIcons.of(route), ShellTarget.App(route), iconSize = 24.dp)
        }
    }
}

internal sealed interface DesktopTarget {
    data class App(val route: AppRoute) : DesktopTarget
    data object Profile : DesktopTarget
}

internal fun desktopNavState(
    tabs: ShellTabs,
    target: DesktopTarget,
    backTarget: DesktopTarget,
    onSelect: (DesktopTarget) -> Unit,
): ShellNavState = ShellNavState(
    tabs = tabs,
    target = target.toShell(),
    onSelect = { tab -> tab.target.toDesktop()?.let(onSelect) },
    // 从「我的」进去的子页，仍让那一格高亮
    highlightOf = { current ->
        val subPage = current is ShellTarget.App && current.route != AppRoute.Main
        if (subPage && backTarget == DesktopTarget.Profile) backTarget.toShell() else current
    },
)

internal fun DesktopTarget.toShell(): ShellTarget = when (this) {
    is DesktopTarget.App -> ShellTarget.App(route)
    DesktopTarget.Profile -> profileTarget
}

internal fun ShellTarget.toDesktop(): DesktopTarget? = when (this) {
    is ShellTarget.App -> DesktopTarget.App(route)
    profileTarget -> DesktopTarget.Profile
    else -> null
}

/**
 * 设置里的「默认启动 Tab」→ 开场那一页。存的可以是格子 id、规范化值或某个功能的路由 id；
 * 不在当前底栏上（被换掉了）回首页，认不出的值回日程。旧路由 id 先按路由规范化再认
 * （并存期的「新思源」`lms_new` 现在就是思源学堂 `lms`），免得被当成认不出的值落到日程。
 */
internal fun desktopStartTarget(defaultTab: String, tabs: ShellTabs = desktopTabs()): DesktopTarget {
    val legacy = appRouteOf(defaultTab.trim())?.let(BottomBarTabs::tabId)?.takeIf { it in tabs.ids }
    val raw = when {
        defaultTab in tabs.ids -> defaultTab
        legacy != null -> legacy
        else -> SettingsStore.normalizeDefaultTab(defaultTab)
    }
    val id = BottomBarTabs.defaultTab(raw, tabs.ids)
    return tabs.byId(id)?.target?.toDesktop() ?: DesktopTarget.App(AppRoute.Main)
}
