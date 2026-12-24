package com.xjtu.toolbox.qrlogin

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.xjtu.toolbox.auth.SessionManager
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.library.LibrarySeatQr

private fun SessionManager.qrTransport(epoch: Long): CasQrLogin.Transport =
    AppCasQrTransport(this, epoch)

@Composable
fun QrLoginScreen(
    sessionManager: SessionManager?,
    onBack: () -> Unit,
    onLibrarySeat: (LibrarySeatQr) -> Unit = {},
) {
    val login = com.xjtu.toolbox.auth.LocalAppLoginState.current
    val epoch = AccountContext.switchEpoch
    MobileQrLoginScreen(
        epoch = epoch, sessionKey = sessionManager,
        transport = { sessionManager?.qrTransport(epoch) },
        nickname = login.cachedNickname, username = login.activeUsername,
        camera = AndroidQrCamera, onBack = onBack, onLibrarySeat = onLibrarySeat,
    )
}

internal object AndroidQrCamera : QrCamera {
    @Composable
    override fun RequestPermission(result: (Boolean) -> Unit) {
        val context = LocalContext.current
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { result(it) }
        LaunchedEffect(Unit) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED) result(true)
            else launcher.launch(Manifest.permission.CAMERA)
        }
    }

    @Composable
    override fun Preview(modifier: Modifier, onResult: (String) -> Unit, onFailure: () -> Unit) {
        QrScannerView(modifier, onResult)
    }

    @Composable
    override fun NavigationAppearance(scanning: Boolean) {
        // 取景时小白条压在暗的取景画面上，换成浅色才看得清；离开时还原。状态栏在实色标题栏上，跟随主题不动
        val view = androidx.compose.ui.platform.LocalView.current
        if (!view.isInEditMode) {
            androidx.compose.runtime.DisposableEffect(scanning) {
                // 图书馆页内扫码开在单独的 Dialog 窗口里，要改的是那个窗口
                val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
                    ?: (view.context as? android.app.Activity)?.window
                val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
                val lightNav = controller?.isAppearanceLightNavigationBars
                if (scanning && controller != null) controller.isAppearanceLightNavigationBars = false
                onDispose {
                    if (controller != null && lightNav != null) controller.isAppearanceLightNavigationBars = lightNav
                }
            }
        }
    }
}
