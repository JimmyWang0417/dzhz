package com.xjtu.toolbox.main

import com.xjtu.toolbox.core.l10n.CoreStrings
import io.github.dzhz.ui.overlay.DialogButtons
import androidx.compose.runtime.Composable
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.overlay.RoundDialog

/** 某个站点登录失败、疑似密码已改：暂停其他系统的自动登录，提示去更新密码。什么时候弹由各端决定。 */
@Composable
fun PasswordInvalidatedDialog(
    /** 触发的那个站点。 */
    siteName: String,
    onDismiss: () -> Unit,
    onUpdatePassword: () -> Unit,
) {
    val strings = CoreStrings.current
    BackHandler(onBack = onDismiss)
    RoundDialog(
        show = true,
        title = strings.passwordInvalidatedTitle,
        summary = strings.passwordInvalidatedSummary(siteName),
        onDismissRequest = onDismiss,
    ) {
        DialogButtons(
            strings.passwordInvalidatedUpdate,
            {
                onDismiss()
                onUpdatePassword()
            },
            cancel = strings.passwordInvalidatedLater,
            onCancel = onDismiss,
        )
    }
}
