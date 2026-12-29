package com.xjtu.toolbox.main

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf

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
            Log.w(TAG, "未知路由，忽略：$id") // l10n-ignore — 内部诊断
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

    fun canOpen(route: AppRoute): Boolean =
        mobileRoutePolicy.canOpen(route, demo, com.xjtu.toolbox.dev.DemoOptions.isActive(), ::notify)

    internal fun canSelect(tab: BarTab): Boolean {
        if (isDemoTabAvailable(tab) || !demo) return canOpen(tab.route ?: AppRoute.Main)
        notify(com.xjtu.toolbox.demo.DEMO_UNAVAILABLE)
        return false
    }

    internal val seatRequests get() = navigator.seatRequests

    internal fun isScanning() = navigator.current == AppRoute.QrScan

    internal fun scannedSeat(seat: LibrarySeatQr, dismiss: () -> Unit) {
        val standalone = offMain?.takeIf { navigator.backStack.size == 1 && navigator.current == AppRoute.QrScan }
        // At the root of a separate window the handoff itself closes the scanner.
        com.xjtu.toolbox.qrlogin.openScannedSeat(seat, { if (standalone == null) dismiss() }) {
            if (standalone != null) standalone(MainHandoff.Request.Seat(it)) else openSeat(it)
        }
    }

    internal fun openSeat(request: LibraryFocus.Request) {
        if (request.current()) tryOpen(AppRoute.Library, asPage = false, seat = request)
    }

    /** 只有本窗口实际切到目标页面才返回 true。拒绝导航或转交其他窗口都不能确认通知。 */
    internal fun tryOpen(route: AppRoute, asPage: Boolean = false, seat: LibraryFocus.Request? = null): Boolean {
        var landed = false
        navigator.openMobileRoute(
            tabs, route, demo, com.xjtu.toolbox.dev.DemoOptions.isActive(),
            isOnline = ::isOnline,
            hasCredentials = { loginState.hasCredentials },
            recordSiteUse = { recordSiteUse(credentialStore, it) },
            asPage = asPage, showPayment = { showPaymentCode = true },
            notify = ::notify,
            onLanding = { landed = true },
            scannedSeat = seat,
            intercept = { target ->
                val handOff = offMain
                when {
                    target == AppRoute.Agent && pidaiOverlay?.invoke() == true -> true
                    handOff != null && (target == AppRoute.Main || !asPage && landsOnBar(target)) -> {
                        handOff(if (seat != null) MainHandoff.Request.Seat(seat) else MainHandoff.Request.Route(target))
                        true
                    }
                    else -> false
                }
            },
        )
        if (!landed) return false
        val tab = tabs.bar.firstOrNull { it.route == route }
        return when {
            route == AppRoute.Main -> true
            tab != null && !asPage -> true
            route == AppRoute.PaymentCode -> true
            else -> navigator.current == route
        }
    }

    /** 切到底栏 [tab]，顺带退回主界面；用户已把它移出底栏时改为打开那一页。 */
    fun selectTab(tab: BottomTab) {
        offMain?.let { handOff ->
            handOff(MainHandoff.Request.Tab(tab))
            return
        }
        navigator.selectTab(tabs, tab, ::open, ::canSelect)
    }

    fun back() {
        navigator.popBackStack()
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

/** 会话预热据此挑站点。 */
internal fun recordSiteUse(credentialStore: CredentialStore, type: LoginType) {
    runCatching { credentialStore.recordSiteUse(type.siteKey()) }
}

/**
 * 一镜到底直接起独立页，不经 [AppRouter.open]：同样的三笔账在这里记上，学期总结和会话预热不漏这一次。
 * 独立页只在非演示、有凭据时才会走（见 `seamlessOpener`），所以不再判演示。
 */
internal fun recordStandaloneOpen(credentialStore: CredentialStore, route: AppRoute) {
    recordMobileOpen(route)
    route.loginType?.let { recordSiteUse(credentialStore, it) }
    recordLanded(route)
}
