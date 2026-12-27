package com.xjtu.toolbox.main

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
    BackHandler(onBack = onDismiss)
    RoundDialog(
        show = true,
        title = "登录密码可能已变更",
        summary = "「$siteName」登录失败，已暂停自动登录以免账号被锁，请更新密码。",
        onDismissRequest = onDismiss,
    ) {
        DialogButtons(
            "去更新密码",
            {
                onDismiss()
                onUpdatePassword()
            },
            cancel = "稍后",
            onCancel = onDismiss,
        )
    }
}
