package com.xjtu.toolbox.mobile

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.qrlogin.QrScanScreen

/** 扫码与确认使用公共页面。只为当前的真实账号提供登录会话。 */
@Composable
internal fun KtorQrScanPage(context: KtorPageContext) {
    val workspace = context.workspace
    QrScanScreen(
        camera = context.platform.qrCamera,
        account = workspace,
        accountLabel = if (context.isDemo) null else listOfNotNull(workspace.nickname, workspace.accountId)
            .filter { it.isNotBlank() }.distinct().joinToString(" · ").ifBlank { null },
        transport = {
            if (workspace.isDemo || !workspace.isCurrent()) null
            else workspace.accounts.qrTransport(workspace.epoch, workspace.accountId)
        },
        onBack = context.back,
        onSeat = { seat ->
            LibraryFocus.request(seat.focusTarget())
            val onLibrary = context.navigator.backStack.dropLast(1).lastOrNull() == AppRoute.Library
            context.back()
            if (!onLibrary) context.open(AppRoute.Library)
        },
    )
}
