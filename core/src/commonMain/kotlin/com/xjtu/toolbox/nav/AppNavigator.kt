package com.xjtu.toolbox.nav

import io.github.dzhz.ui.nav.ExpandOrigins
import com.xjtu.toolbox.main.MainTabState
import com.xjtu.toolbox.main.selectedOf
import top.yukonga.miuix.kmp.nav.core.NavBackStack

/**
 * miuix-nav 返回栈上的三个操作：压栈、出栈、退到某一页。
 *
 * 只管栈本身。「去某个地方」要不要先登录、是不是切 tab、付款码之类的覆盖层，
 * 统一在 [com.xjtu.toolbox.main.AppRouter.open] 里决定，别处不要直接调这里的 [navigate]。
 */
class AppNavigator(val backStack: NavBackStack, private val dropEmbeddedFocus: () -> Unit = {}) {

    val seatRequests = com.xjtu.toolbox.library.LibraryFocus.Inbox()

    /** 栈顶页面。栈空（理论上不会）时当作首页。 */
    val current: AppRoute
        get() = backStack.lastOrNull() as? AppRoute ?: AppRoute.Main

    /** 固定页共用 Main 栈项。回调执行时区分底栏实例与同路由的详情页。 */
    fun isVisibleRoute(tabs: MainTabState, route: AppRoute, tabId: String?, visible: Boolean): Boolean {
        if (!visible) return false
        if (tabId == null) return current == route
        if (current != AppRoute.Main || tabs.bar.isEmpty()) return false
        val selected = tabs.bar.selectedOf(tabs.selectedId)
        return selected.id == tabId && selected.route == route
    }

    /**
     * 跳转到 [route]。
     *
     * - 栈顶已经是它：什么都不做（原来的 `launchSingleTop` 语义，也挡住连点两下）；
     * - 它已经在栈里、但不在栈顶：退回到它。miuix-nav 要求栈里每一页的键都不同，
     *   同一个路由推两次会直接抛异常，所以不能再压一层；
     * - 否则压栈。
     */
    fun navigate(route: AppRoute) {
        seatRequests.clear()
        when {
            backStack.lastOrNull() == route -> Unit
            route in backStack -> popUntil { it == route }
            else -> {
                ExpandOrigins.onPush(route, aboveRoot = backStack.size == 1)
                backStack.add(route)
            }
        }
    }

    /** 返回上一页。只剩首页时不动，交给系统（退到桌面）。 */
    fun popBackStack(): Boolean = if (backStack.size > 1) {
        seatRequests.clear()
        dropEmbeddedFocus()
        backStack.removeAt(backStack.lastIndex)
        true
    } else {
        false
    }

    /** 一直退到 [predicate] 命中的那一页为止，至少留下首页。 */
    fun popUntil(predicate: (AppRoute) -> Boolean) {
        seatRequests.clear()
        while (backStack.size > 1 && (backStack.last() as? AppRoute)?.let(predicate) != true) {
            dropEmbeddedFocus()
            backStack.removeAt(backStack.lastIndex)
        }
    }

    /** 日程等原生格被移走时走正常的页面入口，仍由统一策略检查网络和登录。 */
    fun selectTab(
        tabs: MainTabState,
        tab: com.xjtu.toolbox.main.BottomTab,
        open: (AppRoute) -> Unit,
        canSelect: (com.xjtu.toolbox.main.BarTab) -> Boolean = { true },
    ) {
        val item = tabs.bar.firstOrNull { it.core == tab }
        if (item == null) tab.route?.let(open)
        else if (canSelect(item)) selectBarTab(tabs, item.id)
    }

    fun selectBarTab(tabs: MainTabState, id: String) {
        seatRequests.clear()
        tabs.selectedId = id
        if (backStack.size > 1) {
            ExpandOrigins.clear()
            popUntil { it == AppRoute.Main }
        }
    }

    /** 原生格、用户固定的格、覆盖层和普通详情共用同一个落点决策。 */
    fun land(tabs: MainTabState, route: AppRoute, asPage: Boolean = false, showPaymentCode: () -> Unit) {
        val tab = tabs.bar.firstOrNull { it.route == route }
        when {
            route == AppRoute.Main -> selectBarTab(tabs, tabs.selectedId)
            tab != null && !asPage -> selectBarTab(tabs, tab.id)
            route == AppRoute.PaymentCode -> showPaymentCode()
            else -> navigate(route)
        }
    }
}
