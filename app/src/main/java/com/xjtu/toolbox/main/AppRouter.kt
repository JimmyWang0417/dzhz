package com.xjtu.toolbox.main

import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.demo.isAvailableInDemo
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.ExpandOrigins
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.nav.maintenanceRoutes
import kotlinx.coroutines.launch

/** 主界面选中的底栏格（[BarTab.id]）与底栏上有哪几格，放在导航根部，跳转时可直接切。 */
@Stable
class MainTabState(initialId: String) {
    private val current = mutableStateOf(initialId)

    /** 切过来之前在哪几格，最近的在最后。每格只记一次，最多记「底栏格数 − 1」步：页签页常驻，限的是能退几步。 */
    private val history = ArrayDeque<String>()

    /** 这一次切换是不是返回键退回来的：外壳据此让当前页缩回自己的按钮，而不是让上一页再放大一次。 */
    var returning by mutableStateOf(false)
        private set

    var selectedId: String
        get() = current.value
        set(value) {
            if (value == current.value) return
            history.remove(current.value)
            history.addLast(current.value)
            val limit = (bar.size - 1).coerceAtLeast(0)
            while (history.size > limit) history.removeFirst()
            history.remove(value)
            returning = false
            current.value = value
        }

    /** 底栏从左到右的格子，跟着设置变（MainScreen 收集）。 */
    var bar by mutableStateOf(BottomTab.entries.map { BarTab.of(it) })

    fun select(tab: BottomTab) {
        selectedId = tab.name
    }

    /** 兜底回首页：不记入历史。记了的话，返回键会在首页和原页之间来回切，永远退不出 App。 */
    fun jumpHome() {
        returning = false
        current.value = BottomTab.HOME.name
    }

    /** 退回上一格；没有可退的（或那几格已经不在底栏上）返回 false。 */
    fun back(onBar: Set<String>): Boolean {
        while (history.isNotEmpty()) {
            val previous = history.removeLast()
            if (previous == current.value || previous !in onBar) continue
            returning = true
            current.value = previous
            return true
        }
        return false
    }

    companion object {
        val Saver = Saver<MainTabState, String>(
            save = { it.selectedId },
            restore = { MainTabState(it) },
        )
    }
}

/**
 * 全应用唯一的跳转入口 [open]。按路由自己的声明处理：维护中提示、按需自动登录
 * （失败时可离线的页面照样打开）、没网提示；日程/屁岱切 tab，付款码开覆盖层，其余压栈。
 * 提示走 App 自己的一句话气泡（[toast]），主界面和子页面同一个。
 */
@Stable
class AppRouter(
    private val navigator: AppNavigator,
    private val tabs: MainTabState,
    private val loginState: AppLoginState,
    private val credentialStore: CredentialStore,
    private val context: Context,
    private val demo: Boolean = false,
) {
    /** 正在显示的付款码覆盖层。 */
    var showPaymentCode by mutableStateOf(false)

    /** 按字符串 ID 打开（深链、通知、屁岱给的建议）。认不出来的写日志、原地不动。 */
    fun open(id: String) {
        val route = appRouteOf(id)
        if (route == null) {
            Log.w(TAG, "未知路由，忽略：$id")
            return
        }
        open(route)
    }

    /**
     * 打开小岱时能不能就地弹出大半屏（不在首页时都能）：能就弹并返回 true。由 AppRoot 接上。
     * 各页的小岱卡片、「问小岱」都走 [open]，统一在这里改成从悬浮球弹出，不整页跳走。
     */
    var pidaiOverlay: (() -> Boolean)? = null

    /**
     * 这个 router 不在主界面上（一镜到底的独立页）时由宿主接上：底栏格、切 tab、回主界面这些只在主界面成立，
     * 交给它（宿主关掉独立页、让主界面去做，见 [MainHandoff]）。null = 就是主界面。
     */
    internal var offMain: ((MainHandoff.Request) -> Unit)? = null

    fun open(route: AppRoute) { tryOpen(route) }

    /** 从某个子页借用功能时，保留来路，哪怕该功能也在底栏。 */
    fun openAsPage(route: AppRoute) { tryOpen(route, asPage = true) }

    /** [open] 这一页是切到底栏那格（而不是压栈）。 */
    fun landsOnBar(route: AppRoute): Boolean = tabs.bar.any { it.route == route }

    fun canOpen(route: AppRoute): Boolean {
        if (demo != com.xjtu.toolbox.dev.DemoOptions.isActive()) return false
        if (!demo || route.isAvailableInDemo() || route.isDemoPluginRoute()) return true
        notify(DEMO_UNAVAILABLE)
        return false
    }

    internal fun canSelect(tab: BarTab): Boolean {
        if (isDemoTabAvailable(tab) || !demo) return canOpen(tab.route ?: AppRoute.Main)
        notify(DEMO_UNAVAILABLE)
        return false
    }

    /** 只有本窗口实际切到目标页面才返回 true。拒绝导航或转交其他窗口都不能确认通知。 */
    internal fun tryOpen(route: AppRoute, asPage: Boolean = false): Boolean {
        if (!canOpen(route)) return false
        if (demo) {
            return go(route, asPage)
        }
        if (route is AppRoute.Agent && pidaiOverlay?.invoke() == true) return false
        // 不在主界面上、又是只在主界面成立的去处：原样交过去，记账、登录、联网提示都由主界面那一侧做一次
        offMain?.let { handOff ->
            if (route == AppRoute.Main || !asPage && landsOnBar(route)) {
                handOff(MainHandoff.Request.Route(route))
                return false
            }
        }
        maintenanceRoutes[route]?.let { label ->
            notify("$label 学校系统维护中，暂不可用")
            return false
        }
        recordOpenUsage(route)
        val type = route.loginType
        return when {
            type != null -> openWithLogin(route, type, asPage)
            route.needsNetwork && !isOnline() -> {
                notify("该功能需要联网使用，请检查网络连接")
                false
            }
            else -> go(route, asPage)
        }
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
        tabs.selectedId = id
        if (navigator.backStack.size > 1) {
            ExpandOrigins.clear() // 首页格子不在原处了，返回动画别再往那儿缩
            navigator.popUntil { it == AppRoute.Main }
        }
    }

    fun back() {
        navigator.popBackStack()
    }

    /** 真正落地：底栏上有它就切 tab，付款码开覆盖层，其余压栈。 */
    private fun go(route: AppRoute, asPage: Boolean): Boolean {
        val tab = tabs.bar.firstOrNull { it.route == route }
        if (!demo) recordLanded(route)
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

    private fun openWithLogin(route: AppRoute, type: LoginType, asPage: Boolean): Boolean {
        recordSiteUse(credentialStore, type)
        if (!isOnline()) {
            if (route.offlineCapable) {
                val opened = go(route, asPage)
                notify("无网络连接，展示已缓存数据")
                return opened
            }
            notify("该功能需要联网使用，请检查网络连接")
            return false
        }
        // 没账号又不能空着看的页面，进去也只有一句「请先登录」，不如当场说
        if (!loginState.hasCredentials && !route.usableWithoutAccount) {
            notify("请先登录后使用${type.label}")
            return false
        }
        // 页面先进，登录在页面里等（见 LoginGate）：不在外面弹窗挡着
        return go(route, asPage)
    }

    private fun notify(message: String) = com.xjtu.toolbox.platform.showBriefMessage(message)

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private companion object {
        const val TAG = "AppRouter"
    }
}

/** 学期总结用：只记功能页，带参数的（网址、帖子号）不记。 */
internal fun recordOpenUsage(route: AppRoute) {
    if (route.id.none { it == '?' || it == '/' }) com.xjtu.toolbox.termreport.AppUsage.add("open:${route.id}")
}

/** 真正落到了这一页（小游戏解锁、常用排序据此记）。 */
internal fun recordLanded(route: AppRoute) = com.xjtu.toolbox.game.GameStore.recordOpened(route.id)

/** 会话预热据此挑站点。 */
internal fun recordSiteUse(credentialStore: CredentialStore, type: LoginType) {
    runCatching { credentialStore.recordSiteUse(type.siteKey()) }
}

/**
 * 一镜到底直接起独立页，不经 [AppRouter.open]：同样的三笔账在这里记上，学期总结和会话预热不漏这一次。
 * 独立页只在非演示、有凭据时才会走（见 `seamlessOpener`），所以不再判演示。
 */
internal fun recordStandaloneOpen(credentialStore: CredentialStore, route: AppRoute) {
    recordOpenUsage(route)
    route.loginType?.let { recordSiteUse(credentialStore, it) }
    recordLanded(route)
}

internal fun isDemoTabAvailable(tab: BarTab?): Boolean = when (tab?.core) {
    BottomTab.HOME, BottomTab.COURSES, BottomTab.PROFILE -> true
    else -> tab?.route?.let { it.isAvailableInDemo() || it.isDemoPluginRoute() } == true
}

private fun AppRoute.isDemoPluginRoute(): Boolean = when (this) {
    AppRoute.Plugins, is AppRoute.Plugin, is AppRoute.PluginDetail, is AppRoute.PluginTools, is AppRoute.PluginWeb -> true
    else -> false
}
