package com.xjtu.toolbox.qrlogin

import android.Manifest
import android.app.Activity
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.xjtu.toolbox.platform.SystemPermission
import com.xjtu.toolbox.util.AndroidPermission

/** 扫一扫、匹配交友、联机对战共用的安卓相机。 */
class AndroidQrCamera(context: Context) : QrCamera {
    override val permission: SystemPermission = AndroidPermission(context, Manifest.permission.CAMERA)

    @Composable
    override fun Preview(modifier: Modifier, onResult: (String) -> Unit, onFailure: () -> Unit) =
        QrScannerView(modifier, onResult, onFailure)

    /** 取景时小白条压在暗的画面上，换成浅色才看得清；离开时还原。状态栏在实色标题栏上，跟随主题不动。 */
    @Composable
    override fun NavigationAppearance(scanning: Boolean) {
        val view = LocalView.current
        if (view.isInEditMode) return
        DisposableEffect(scanning) {
            // 图书馆页内扫码开在单独的 Dialog 窗口里，要改的是那个窗口
            val window = (view.parent as? DialogWindowProvider)?.window ?: (view.context as? Activity)?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            val lightNav = controller?.isAppearanceLightNavigationBars
            if (scanning && controller != null) controller.isAppearanceLightNavigationBars = false
            onDispose {
                if (controller != null && lightNav != null) controller.isAppearanceLightNavigationBars = lightNav
            }
        }
    }
}

@Composable
fun rememberAndroidQrCamera(): QrCamera {
    val context = LocalContext.current
    return remember(context) { AndroidQrCamera(context) }
}
