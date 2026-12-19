package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.AwaitSite
import com.xjtu.toolbox.nav.showsBeforeLogin as sharedShowsBeforeLogin
import com.xjtu.toolbox.pay.PaymentCodeDialog

/** Bind the original Android session without starting a login during composition. */
internal fun AppLoginState.mobileLoginSession(): MobileLoginSession {
    val manager = sessionManager
    return MobileLoginSession(
        sessionKey = manager,
        accountId = accountId,
        hasCredentials = { hasCredentials },
        isSiteReady = { type -> manager?.getSiteOrNull(type.siteKey())?.hasLogin == true },
        awaitingMfaInput = manager?.awaitingMfaInput,
        startLogin = { type ->
            val job = siteLogin(type)
            val awaitResult: suspend () -> SiteLoginGateResult = {
                val outcome = job.await()
                SiteLoginGateResult(outcome.error, outcome.retryAfterSeconds)
            }
            awaitResult
        },
    )
}

internal fun AppRoute.showsBeforeLogin(hasCredentials: Boolean, online: Boolean): Boolean =
    sharedShowsBeforeLogin(hasCredentials, online)

/**
 * 付款码覆盖层。它盖在当前页上、不进返回栈，也就不经过页面注册处的门禁：这里自己套一层，
 * 校园卡没登录时先登，已登录直接出码。两个宿主（主界面、一镜到底的独立窗口）共用。
 */
@Composable
internal fun PaymentCodeOverlay(router: AppRouter, loginState: AppLoginState) {
    if (!router.showPaymentCode) return
    val close = { router.showPaymentCode = false }
    val type = requireNotNull(AppRoute.PaymentCode.loginType)
    MobilePaymentOverlay(onDismiss = close, session = loginState.mobileLoginSession()) {
        AwaitSite(loginState, type.siteKey(), onTimeout = close) { PaymentCodeDialog(site = it, onDismiss = close) }
    }
}
