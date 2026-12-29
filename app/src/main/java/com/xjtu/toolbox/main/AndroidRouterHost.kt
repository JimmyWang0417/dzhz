package com.xjtu.toolbox.main

import io.github.dzhz.ui.nav.PageStack
import android.content.Context
import android.util.Log
import android.view.View
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.sharedview.isOnline

/** 公共跳转入口 [AppRouter] 在安卓上的那几件事：账号、网络、记次数。 */
internal class AndroidRouterHost(
    private val loginState: AppLoginState,
    private val credentialStore: CredentialStore,
    private val context: Context,
) : AppRouterHost {
    override val demoActive: Boolean get() = com.xjtu.toolbox.dev.DemoOptions.isActive()
    override val hasCredentials: Boolean get() = loginState.hasCredentials
    override fun isOnline(): Boolean = context.isOnline()
    override fun recordOpenUsage(route: AppRoute) = com.xjtu.toolbox.main.recordOpenUsage(route)
    override fun recordSiteUse(type: LoginType) = recordSiteUse(credentialStore, type)
    override fun onUnknownRoute(id: String) {
        Log.w("AppRouter", "未知路由，忽略：$id") // l10n-ignore
    }
}

/** 这个窗口的返回栈操作：出栈前先收走内嵌 View 的焦点。 */
internal fun androidNavigator(backStack: PageStack, hostView: View) = AppNavigator(backStack) { dropEmbeddedFocus(hostView) }

/**
 * 出栈前拿走内嵌 View（WebView 等）的焦点。它带着焦点被移除时，Android 会在 Compose 应用变更的途中
 * 同步重分配焦点，焦点搜索去组合首页 Pager 里尚未应用的页，抛 "pending composition has not been applied"。
 * 顺带设成不可聚焦，免得重分配时又落回还在退场动画里的它。
 */
private fun dropEmbeddedFocus(root: View) {
    val focused = root.findFocus() ?: return
    if (focused === root) return
    focused.isFocusable = false
    focused.clearFocus()
}

/** 学期总结用：只记功能页，带参数的（网址、帖子号）不记。 */
internal fun recordOpenUsage(route: AppRoute) {
    if (route.id.none { it == '?' || it == '/' }) com.xjtu.toolbox.termreport.AppUsage.add("open:${route.id}")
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
    recordOpenUsage(route)
    route.loginType?.let { recordSiteUse(credentialStore, it) }
    recordLanded(route)
}
