package com.xjtu.toolbox.main

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.demo.isAvailableInDemo
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.nav.ExpandOrigins
import com.xjtu.toolbox.nav.MobileRoutePolicy
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.settings.SettingsStore

/** [AppRouter] 要问各端的几件事。 */
interface AppRouterHost {
    /** 此刻是不是演示账号。切换途中旧页面发来的跳转据此丢掉。 */
    val demoActive: Boolean

    /** 有没有存着账号密码。 */
    val hasCredentials: Boolean

    /** 有没有网；读不出来返回 null，按有网处理。 */
    fun isOnline(): Boolean?

    /** 记一次「打开了这个功能」（学期总结用）。带参数的路由不会传进来。 */
    fun recordOpenUsage(route: AppRoute)

    /** 记一次「用到了这个站点」（会话预热据此挑站点）。 */
    fun recordSiteUse(type: LoginType)

    /** 深链、通知、小岱给的路由 id 认不出来。 */
    fun onUnknownRoute(id: String) {}
}

/**
 * 全应用唯一的跳转入口 [open]。按路由自己的声明处理：维护中提示、按需自动登录
 * （失败时可离线的页面照样打开）、没网提示；日程/屁岱切 tab，付款码开覆盖层，其余压栈。
 * 能不能开的判断在 [MobileRoutePolicy]，这里管落到哪儿。
 */
@Stable
class AppRouter(
    private val navigator: AppNavigator,
    private val tabs: MainTabState,
    private val host: AppRouterHost,
    private val demo: Boolean = false,
) {
    /** 正在显示的付款码覆盖层。 */
    var showPaymentCode by mutableStateOf(false)

    /** 按字符串 ID 打开（深链、通知、屁岱给的建议）。认不出来的原地不动。 */
    fun open(id: String) {
        val route = appRouteOf(id)
        if (route == null) {
            host.onUnknownRoute(id)
            return
        }
        open(route)
    }

    /**
     * 打开小岱时能不能就地弹出大半屏（不在首页时都能）：能就弹并返回 true。由外壳接上。
     * 各页的小岱卡片、「问小岱」都走 [open]，统一在这里改成从悬浮球弹出，不整页跳走。
     */
    var pidaiOverlay: (() -> Boolean)? = null

    /**
     * 这个 router 不在主界面上（安卓一镜到底的独立页）时由宿主接上：底栏格、切 tab、回主界面这些只在主界面成立，
     * 交给它（宿主关掉独立页、让主界面去做，见 [MainHandoff]）。null = 就是主界面。
     */
    var offMain: ((MainHandoff.Request) -> Unit)? = null

    fun open(route: AppRoute) { tryOpen(route) }

    /** 从某个子页借用功能时，保留来路，哪怕该功能也在底栏。 */
    fun openAsPage(route: AppRoute) { tryOpen(route, asPage = true) }

    /** [open] 这一页是切到底栏那格（而不是压栈）。 */
    fun landsOnBar(route: AppRoute): Boolean = tabs.bar.any { it.route == route }

    private val settings = SettingsStore()

    private fun isEnabled(route: AppRoute): Boolean = route != AppRoute.Agent || settings.agentEnabled

    fun canOpen(route: AppRoute): Boolean =
        isEnabled(route) && routePolicy.canOpen(route, demo, host.demoActive, ::notify)

    fun canSelect(tab: BarTab): Boolean {
        if (isDemoTabAvailable(tab) || !demo) return canOpen(tab.route ?: AppRoute.Main)
        notify(DEMO_UNAVAILABLE)
        return false
    }

    /** 只有本窗口实际切到目标页面才返回 true。拒绝导航或转交其他窗口都不能确认通知。 */
    fun tryOpen(route: AppRoute, asPage: Boolean = false): Boolean = isEnabled(route) && routePolicy.tryOpen(
        route = route,
        demo = demo,
        demoActive = host.demoActive,
        isOnline = host::isOnline,
        hasCredentials = { host.hasCredentials },
        recordOpenUsage = host::recordOpenUsage,
        recordSiteUse = host::recordSiteUse,
        recordLanded = ::recordLanded,
        notify = ::notify,
        intercept = { takenOver(it, asPage) },
        navigate = { go(it, asPage) },
    )

    /** 不在这里开：小岱就地弹大半屏；或者不在主界面上、又是只在主界面成立的去处，原样交过去，记账、登录、联网提示都由主界面做一次。 */
    private fun takenOver(route: AppRoute, asPage: Boolean): Boolean {
        if (route is AppRoute.Agent && pidaiOverlay?.invoke() == true) return true
        val handOff = offMain ?: return false
        if (route != AppRoute.Main && (asPage || !landsOnBar(route))) return false
        handOff(MainHandoff.Request.Route(route))
        return true
    }

    /** 切到底栏 [tab]，顺带退回主界面；用户已把它移出底栏时改为打开那一页。 */
    fun selectTab(tab: BottomTab) {
        offMain?.let { handOff ->
            handOff(MainHandoff.Request.Tab(tab))
            return
        }
        if (tabs.bar.none { it.core == tab }) {
            tab.route?.let(::open)
            return
        }
        tabs.bar.firstOrNull { it.core == tab }?.takeIf(::canSelect)?.let { selectBarTab(it.id) }
    }

    private fun selectBarTab(id: String) {
        tabs.jumpTo(id)
        if (navigator.backStack.size > 1) {
            ExpandOrigins.clear() // 首页格子不在原处了，返回动画别再往那儿缩
            navigator.popUntil { it == AppRoute.Main }
        }
    }

    fun back() {
        navigator.popBackStack()
    }

    /**
     * 真正落地：底栏上有它就切 tab，付款码开覆盖层，其余压栈。
     * 要登录的页面也先进，登录在页面里等（见 [LoginGate]）：不在外面弹窗挡着。
     */
    private fun go(route: AppRoute, asPage: Boolean): Boolean {
        val tab = tabs.bar.firstOrNull { it.route == route }
        when {
            route == AppRoute.Main -> selectBarTab(tabs.selectedId)
            tab != null && !asPage -> selectBarTab(tab.id)
            route == AppRoute.PaymentCode -> showPaymentCode = true
            else -> {
                navigator.navigate(route)
                return navigator.current == route
            }
        }
        return true
    }

    private fun notify(message: String) = showBriefMessage(message)
}

private val routePolicy get() = MobileRoutePolicy(AppRoute::isAvailableInDemo, DEMO_UNAVAILABLE)

/** 真正落到了这一页（小游戏解锁、常用排序、通知看没看过据此记）。 */
fun recordLanded(route: AppRoute) {
    com.xjtu.toolbox.game.GameStore.recordOpened(route.id)
    if (route is AppRoute.Browser) com.xjtu.toolbox.notification.recordNoticeOpened(route.url)
}

/** 演示账号能不能选底栏这一格。 */
fun isDemoTabAvailable(tab: BarTab?): Boolean = when (tab?.core) {
    BottomTab.HOME, BottomTab.COURSES, BottomTab.PROFILE -> true
    else -> tab?.route?.let(routePolicy::isAvailableInDemo) == true
}
