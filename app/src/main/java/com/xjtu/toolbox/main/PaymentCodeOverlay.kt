package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.AwaitSite
import com.xjtu.toolbox.pay.PaymentCodeDialog
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 付款码覆盖层。它盖在当前页上、不进返回栈，也就不经过页面注册处的门禁：这里自己套一层，
 * 校园卡没登录时先登，已登录直接出码。两个宿主（主界面、一镜到底的独立窗口）共用。
 */
@Composable
internal fun PaymentCodeOverlay(router: AppRouter, loginState: AppLoginState) {
    if (!router.showPaymentCode) return
    val close = { router.showPaymentCode = false }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LoginGate(
            type = requireNotNull(AppRoute.PaymentCode.loginType),
            title = AppStrings.current.mainPaymentCodeTitle,
            cached = false,
            loginState = loginState,
            onBack = close,
            asCard = true,
        ) {
            AwaitSite(loginState, "campus_card", onTimeout = close) { PaymentCodeDialog(site = it) { close() } }
        }
    }
}
