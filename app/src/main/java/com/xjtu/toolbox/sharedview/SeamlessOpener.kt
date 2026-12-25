package com.xjtu.toolbox.sharedview

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.main.recordStandaloneOpen
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.isStandaloneHostable
import com.xjtu.toolbox.nav.maintenanceRoutes

/**
 * 「从这一块打开某页」在 Android 上的唯一判断：走一镜到底的独立窗口，还是交回调用方自己的转场。
 *
 * 走独立窗口要同时满足：ROM 支持、用户没在设置里关掉（[seamlessEnabled]）、页面能单独托管、
 * 不在底栏上（底栏上的页面是切 tab，#964）、不在维护中、有凭据、非离线页有网。
 *
 * 站点会话还没连上**不挡在这里**：宿主先播系统转场，再由页面条目自带的登录门禁在页内补登，
 * 不会让用户先等一段提示、再看到一个迟到的动画。
 */
internal class SeamlessOpener(
    private val context: Context,
    private val loginState: AppLoginState,
    /** 用户放到底栏上的页面：调用方会切过去，不该另起一个独立窗口。 */
    private val onBar: (AppRoute) -> Boolean,
    /** 真的开了独立窗口：调用方自己的账（首页的常用功能次数）在这里记。 */
    private val onStandalone: (AppRoute) -> Unit = {},
) {
    /** 能走独立窗口就走；否则调 [fallback]（调用方自己的路由或浮层）。 */
    fun open(route: AppRoute, source: SeamlessCardSource?, fallback: (AppRoute) -> Unit) {
        val activity = context.findActivity()
        if (source == null || activity == null || !canHost(route)) {
            fallback(route)
            return
        }
        KitOneTake.openPage(
            activity, route, source,
            // 独立窗口不经 AppRouter.open：学期总结、会话预热的账在这里记
            onStarted = {
                recordStandaloneOpen(CredentialStore(context), route)
                onStandalone(route)
            },
        ) { fallback(route) }
    }

    /**
     * 静态门：这里判的都是**点下去之前就注定开不了**的情况。能开但会话没就绪的页面照走独立窗口，
     * 由宿主在转场之后补登录。
     */
    fun canHost(route: AppRoute): Boolean {
        if (!KitOneTake.supported || !seamlessEnabled(context)) return false
        if (com.xjtu.toolbox.dev.DemoOptions.isActive()) return false
        if (onBar(route) || !isStandaloneHostable(route)) return false
        if (maintenanceRoutes[route] != null) return false
        val type = route.loginType
        if (type != null) {
            // 一个凭据都没存：保留原来的「请先登录」提示，不要开一页空白再让人退回来。
            if (!loginState.hasCredentials) return route.usableWithoutAccount
            // 有缓存的页面断网也能看，交给页面自己的缓存态；没缓存的等有网再说。
            if (!route.offlineCapable && !context.isOnline()) return false
        } else if (route.needsNetwork && !context.isOnline()) {
            return false
        }
        return true
    }
}

/** 设置里的「一镜到底（实验性）」开关，默认关；ROM 不支持时置灰。 */
internal fun seamlessEnabled(context: Context): Boolean = CredentialStore(context).seamlessTransition

/** [com.xjtu.toolbox.nav.LocalSeamlessOpener] 的形状：开不了独立窗口时调 [open]。 */
internal fun seamlessOpener(
    context: Context,
    loginState: AppLoginState,
    onBar: (AppRoute) -> Boolean,
    open: (AppRoute) -> Unit,
): (AppRoute, SeamlessCardSource?) -> Unit {
    val opener = SeamlessOpener(context, loginState, onBar)
    return { route, source -> opener.open(route, source, open) }
}

internal fun Context.isOnline(): Boolean {
    val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = cm.activeNetwork ?: return false
    return cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
