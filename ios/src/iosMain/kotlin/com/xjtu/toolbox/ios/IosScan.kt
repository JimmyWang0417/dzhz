package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.campus.casQrTransport
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.qrlogin.QrScanScreen

/** 公共的扫一扫页接上这台手机的相机和登录会话。 */
@Composable
internal fun IosQrScanPage(context: IosPageContext) {
    val session = context.session
    QrScanScreen(
        camera = IosQrCamera,
        account = session,
        accountLabel = remember(session) { accountLabel(context) },
        transport = { session?.casQrTransport() },
        onBack = context.back,
        onSeat = { seat ->
            LibraryFocus.request(seat.focusTarget())
            // 先把扫一扫退掉，从图书馆返回时不会又回到相机
            context.back()
            context.open(AppRoute.Library)
        },
    )
}

/** 确认页上要写清是哪个账号：昵称和学号都有就都写。 */
private fun accountLabel(context: IosPageContext): String? {
    val account = context.workspace.accounts.current().active?.takeIf { it.accountId == context.session?.accountId } ?: return null
    return listOfNotNull(account.nickname?.takeIf { it.isNotBlank() }, account.accountId).joinToString(" · ")
}
