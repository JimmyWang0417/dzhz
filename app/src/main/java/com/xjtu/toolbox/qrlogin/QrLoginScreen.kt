package com.xjtu.toolbox.qrlogin

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.auth.LocalAppLoginState
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.library.LibrarySeatQr
import io.github.dzhz.ui.overlay.FullScreenOverlay

/** 公共的扫一扫页接上安卓的相机和登录会话。盖在主界面最外层的整屏浮层，和全局搜索同一套层级。 */
@Composable
fun QrLoginScreen(
    sessionManager: SessionManager?,
    onBack: () -> Unit,
    onLibrarySeat: (LibrarySeatQr) -> Unit = {},
) {
    val login = LocalAppLoginState.current
    val account = listOfNotNull(login.cachedNickname, login.activeUsername).filter { it.isNotBlank() }.joinToString(" · ")
    FullScreenOverlay {
        QrScanScreen(
            camera = rememberAndroidQrCamera(),
            account = login.activeUsername,
            accountLabel = account.ifEmpty { null },
            transport = { sessionManager?.let(::AppCasQrTransport) },
            onBack = onBack,
            onSeat = onLibrarySeat,
        )
    }
}
