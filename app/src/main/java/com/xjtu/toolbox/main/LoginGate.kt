package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.AwaitSite
import com.xjtu.toolbox.nav.showsBeforeLogin as sharedShowsBeforeLogin
import com.xjtu.toolbox.pay.PaymentCodeDialog

/**
 * 要登录的页面的门禁：页面先进，登录在页面里等，不在外面弹窗挡着。
 *
 * - [cached]：这一页有上次的内容可看。直接显示内容，登录在后台做——页面自己的取数会等这次登录落定再重放。
 * - 否则先显示「正在连接…」，登上了原地换成内容；等过 15 秒先报超时、给出重试，
 *   登录本身仍在后台跑，成了照样直接进。失败时原因和重试都在页面里，不弹提示。
 *
 * [onBack] 非空时左上角有返回键（压栈的页面）；底栏上的页面没有上一级，不传。
 * [asCard]：等待和失败画成屏幕中间的一张卡，不铺满（盖在页面上的覆盖层用，比如付款码）。
 */
@Composable
internal fun LoginGate(
    type: LoginType,
    title: String,
    cached: Boolean,
    loginState: AppLoginState,
    onBack: (() -> Unit)? = null,
    asCard: Boolean = false,
    content: @Composable () -> Unit,
) {
    val manager = loginState.sessionManager
    SharedLoginGate(
        type = type,
        title = title,
        cached = cached,
        sessionKey = manager,
        accountId = loginState.accountId,
        hasCredentials = { loginState.hasCredentials },
        isSiteReady = { manager?.getSiteOrNull(type.siteKey())?.hasLogin == true },
        awaitingMfaInput = manager?.awaitingMfaInput,
        startLogin = {
            val job = loginState.siteLogin(type)
            val awaitResult: suspend () -> SiteLoginGateResult = {
                val outcome = job.await()
                SiteLoginGateResult(outcome.error, outcome.retryAfterSeconds)
            }
            awaitResult
        },
        onBack = onBack,
        asCard = asCard,
        content = content,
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
    val manager = loginState.sessionManager
    val type = requireNotNull(AppRoute.PaymentCode.loginType)
    MobilePaymentOverlay(
        onDismiss = close,
        sessionKey = manager,
        accountId = loginState.accountId,
        hasCredentials = { loginState.hasCredentials },
        isSiteReady = { manager?.getSiteOrNull(type.siteKey())?.hasLogin == true },
        awaitingMfaInput = manager?.awaitingMfaInput,
        startLogin = {
            val job = loginState.siteLogin(type)
            val awaitResult: suspend () -> SiteLoginGateResult = {
                val outcome = job.await()
                SiteLoginGateResult(outcome.error, outcome.retryAfterSeconds)
            }
            awaitResult
        },
    ) {
        AwaitSite(loginState, type.siteKey(), onTimeout = close) { PaymentCodeDialog(site = it, onDismiss = close) }
    }
}
