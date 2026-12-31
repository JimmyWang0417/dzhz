package com.xjtu.toolbox.auth

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 在页面内部捕获 [AuthExpiredException] 时调用：
 * 1. 把 [route] 对应站点的已缓存登录标记为失效；
 * 2. 退出当前页，由导航根部自动重新打开它（途中按需登录，必要时走 MFA），整个过程对用户透明。
 *
 * [window] 是哪个窗口来重开（[AppLoginState.PendingRetry.window]）：页面不用管，由窗口提供的
 * `LocalAuthExpiry` 填。
 *
 * 同一页在 [AutoReopenGuard.WINDOW_MS] 内只自动重开一次：重登后仍失效（登录能成、页面接口却一直拒绝）
 * 就只退回、不再重开，并提示用户，免得一直「退出 → 重登 → 重开」。
 *
 * 页面内典型用法：
 * ```
 * try { ... }
 * catch (e: AuthExpiredException) {
 *     appLoginState.handleAuthExpired(AppRoute.X, onBack)
 * }
 * ```
 */
fun AppLoginState.handleAuthExpired(
    route: AppRoute,
    onBack: () -> Unit,
    window: String = AppLoginState.PendingRetry.MAIN_WINDOW,
) {
    when (autoReopenDecision(route)) {
        AutoReopenGuard.Decision.REOPEN -> markStaleAndRetry(route, window)
        // 同一次失效的其它请求：已经在等重开了，别再清登录（重开那边可能已经重登上了）
        AutoReopenGuard.Decision.DUPLICATE -> Unit
        AutoReopenGuard.Decision.GIVE_UP -> {
            android.util.Log.w("AppLoginState", "handleAuthExpired(${route.id}): 刚自动重开过仍失效，不再重开") // l10n-ignore
            route.loginType?.let(this::clearLogin)
            com.xjtu.toolbox.platform.showFailure(AppStrings.current.authReloginFailed)
        }
    }
    onBack()
}

/** 不离开页面，清掉 [route] 站点的登录再登一次；登录任务与门禁共用，可能弹短信验证。 */
suspend fun AppLoginState.relogin(route: AppRoute): Boolean {
    val type = route.loginType ?: return false
    clearLogin(type)
    return siteLogin(type).await().ok
}
