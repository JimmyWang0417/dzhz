package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.flow.StateFlow

/** Payment opens above the current page and never becomes a navigation destination. */
@Composable
fun MobilePaymentOverlay(
    onDismiss: () -> Unit,
    sessionKey: Any?,
    accountId: String?,
    hasCredentials: () -> Boolean,
    isSiteReady: () -> Boolean,
    awaitingMfaInput: StateFlow<Boolean>?,
    startLogin: () -> (suspend () -> SiteLoginGateResult),
    content: @Composable () -> Unit,
) {
    key(sessionKey, accountId) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            SharedLoginGate(
                type = requireNotNull(AppRoute.PaymentCode.loginType),
                title = "付款码",
                cached = false,
                sessionKey = sessionKey,
                accountId = accountId,
                hasCredentials = hasCredentials,
                isSiteReady = isSiteReady,
                awaitingMfaInput = awaitingMfaInput,
                startLogin = startLogin,
                onBack = onDismiss,
                asCard = true,
                content = content,
            )
        }
    }
}
