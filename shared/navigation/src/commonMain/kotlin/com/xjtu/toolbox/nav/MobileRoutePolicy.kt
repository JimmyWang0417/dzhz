package com.xjtu.toolbox.nav

import com.xjtu.toolbox.navigation.l10n.NavigationStrings
import com.xjtu.toolbox.auth.LoginType

/** Android 与鸿蒙共用的路由入口策略。演示名单与提示语由调用方传入既有的演示定义。 */
class MobileRoutePolicy(
    private val demoRouteAvailable: (AppRoute) -> Boolean,
    private val demoUnavailableMessage: String,
    private val maintenance: Map<AppRoute, String> = maintenanceRoutes,
) {
    fun isAvailableInDemo(route: AppRoute): Boolean = demoRouteAvailable(route) || when (route) {
        AppRoute.Plugins, is AppRoute.Plugin, is AppRoute.PluginDetail,
        is AppRoute.PluginTools, is AppRoute.PluginWeb -> true
        else -> false
    }

    fun canOpen(route: AppRoute, demo: Boolean, demoActive: Boolean, notify: (String) -> Unit): Boolean {
        if (demo != demoActive) return false
        if (!demo || isAvailableInDemo(route)) return true
        notify(demoUnavailableMessage)
        return false
    }

    /**
     * [intercept] 由宿主处理覆盖层或把请求交给主界面，接手时返回 true。
     * [isOnline] 读取宿主的网络状态，未知时不宣称断网，后续以请求结果为准，[hasCredentials] 读取内存中的账号可用状态。
     * 回调同步按顺序执行，实际的页面跳转和页面内登录由宿主负责。
     * [navigate] 返回有没有真的落到那一页，原样交回；没走到这一步（被拦、没网、没账号）返回 false。
     */
    fun tryOpen(
        route: AppRoute,
        demo: Boolean,
        demoActive: Boolean,
        isOnline: () -> Boolean?,
        hasCredentials: () -> Boolean,
        recordOpenUsage: (AppRoute) -> Unit,
        recordSiteUse: (LoginType) -> Unit,
        recordLanded: ((AppRoute) -> Unit)?,
        notify: (String) -> Unit,
        intercept: (AppRoute) -> Boolean = { false },
        navigate: (AppRoute) -> Boolean,
    ): Boolean {
        if (!canOpen(route, demo, demoActive, notify)) return false
        if (demo) return navigate(route)
        if (intercept(route) || isUnderMaintenance(route, notify)) return false
        if (route.id.none { it == '?' || it == '/' }) recordOpenUsage(route)

        val type = route.loginType
        // 站点使用记录供会话预热参考，写入失败时仍继续打开流程。
        if (type != null) runCatching { recordSiteUse(type) }
        val offline = isRouteOffline(route, type, isOnline)
        if (!canProceedForConnectivity(route, type, offline, hasCredentials, notify)) return false

        recordLanded?.invoke(route)
        val opened = navigate(route)
        if (offline) notify(NavigationStrings.current.routeOfflineCached)
        return opened
    }

    /** 不关心有没有落地的 [tryOpen]。 */
    fun open(
        route: AppRoute,
        demo: Boolean,
        demoActive: Boolean,
        isOnline: () -> Boolean?,
        hasCredentials: () -> Boolean,
        recordOpenUsage: (AppRoute) -> Unit,
        recordSiteUse: (LoginType) -> Unit,
        recordLanded: ((AppRoute) -> Unit)?,
        notify: (String) -> Unit,
        intercept: (AppRoute) -> Boolean = { false },
        navigate: (AppRoute) -> Unit,
    ) {
        tryOpen(
            route, demo, demoActive, isOnline, hasCredentials, recordOpenUsage, recordSiteUse, recordLanded, notify, intercept,
        ) {
            navigate(it)
            true
        }
    }

    private fun isUnderMaintenance(route: AppRoute, notify: (String) -> Unit): Boolean {
        val label = maintenance[route] ?: return false
        notify(NavigationStrings.current.routeMaintenance(label))
        return true
    }

    private fun isRouteOffline(route: AppRoute, type: LoginType?, isOnline: () -> Boolean?): Boolean =
        (type != null || route.needsNetwork) && isOnline() == false

    private fun canProceedForConnectivity(
        route: AppRoute,
        type: LoginType?,
        offline: Boolean,
        hasCredentials: () -> Boolean,
        notify: (String) -> Unit,
    ): Boolean {
        if (offline && (type == null || !route.offlineCapable)) {
            notify(NavigationStrings.current.routeRequiresNetwork)
            return false
        }
        if (!offline && type != null && !route.usableWithoutAccount && !hasCredentials()) {
            notify(NavigationStrings.current.routeRequiresLogin(type.label))
            return false
        }
        return true
    }
}
