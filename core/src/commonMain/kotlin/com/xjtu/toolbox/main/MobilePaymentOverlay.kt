package com.xjtu.toolbox.main

import com.xjtu.toolbox.core.l10n.CoreStrings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.nav.AppRoute

/** Payment opens above the current page and never becomes a navigation destination. */
@Composable
fun MobilePaymentOverlay(
    onDismiss: () -> Unit,
    session: MobileLoginSession,
    content: @Composable () -> Unit,
) {
    key(session.sessionKey, session.accountId) {
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            SharedLoginGate(
                type = requireNotNull(AppRoute.PaymentCode.loginType),
                title = CoreStrings.current.mainPaymentCodeTitle,
                cached = false,
                session = session,
                onBack = onDismiss,
                asCard = true,
                content = content,
            )
        }
    }
}
