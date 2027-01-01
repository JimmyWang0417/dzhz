package com.xjtu.toolbox.qrlogin

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.auth.LocalAppLoginState
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.library.parseLibrarySeatQr
import kotlinx.coroutines.launch

/**
 * 「我的」页扫一扫：电脑端的统一身份认证登录码，或图书馆桌面上的座位码。
 * 座位码不在这里处理，交给 [onLibrarySeat] 跳图书馆页——那边有平面图、我的预约、换座，
 * 这里只负责认码。界面与状态机复用 [SharedQrScanScreen]。
 */
@Composable
fun QrLoginScreen(
    sessionManager: SessionManager?,
    onBack: () -> Unit,
    onLibrarySeat: (LibrarySeatQr) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loginState = LocalAppLoginState.current
    val appStrings = AppStrings.current

    /** 确认页上展示的账号。昵称优先，没有就用学号。 */
    val accountLabel = remember(loginState.cachedNickname, loginState.activeUsername) {
        formatQrAccountLabel(loginState.cachedNickname, loginState.activeUsername)
    }

    fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    var state by remember {
        mutableStateOf<QrScanUiState>(
            if (hasCameraPermission()) QrScanUiState.Scanning else QrScanUiState.NeedPermission
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        state = if (granted) QrScanUiState.Scanning else QrScanUiState.PermissionDenied
    }

    LaunchedEffect(Unit) {
        if (state is QrScanUiState.NeedPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun onDecoded(scanned: String) {
        if (state !is QrScanUiState.Scanning) return
        parseLibrarySeatQr(scanned)?.let {
            onLibrarySeat(it)
            return
        }
        if (!CasQrLogin.isXjtuQrLogin(scanned)) {
            state = QrScanUiState.Error(
                message = appStrings.qrUnrecognized,
                canRescan = true,
                title = appStrings.qrUnrecognizedTitle,
            )
            return
        }
        val mgr = sessionManager
        if (mgr == null) {
            state = QrScanUiState.Error(appStrings.qrNotLoggedIn, canRescan = false)
            return
        }
        state = QrScanUiState.Notifying(scanned)
        scope.launch {
            state = when (val r = CasQrLogin.markScanned(AppCasQrTransport(mgr), scanned)) {
                is CasQrLogin.Result.Scanned -> QrScanUiState.Confirm(r)
                else -> r.toQrScanError(appStrings.qrActionIncomplete)
            }
        }
    }

    fun runAuthorize(scan: CasQrLogin.Result.Scanned) {
        if (state !is QrScanUiState.Confirm) return
        state = QrScanUiState.Authorizing
        scope.launch {
            state = when (val r = scan.confirm()) {
                is CasQrLogin.Result.Success -> QrScanUiState.Success
                else -> r.toQrScanError(appStrings.qrActionIncomplete)
            }
        }
    }

    val scanning = state is QrScanUiState.Scanning

    // 取景时小白条压在暗的取景画面上，换成浅色才看得清；离开时还原。状态栏在实色标题栏上，跟随主题不动
    val view = LocalView.current
    if (!view.isInEditMode) {
        DisposableEffect(scanning) {
            // 图书馆页内扫码开在单独的 Dialog 窗口里，要改的是那个窗口
            val window = (view.parent as? DialogWindowProvider)?.window
                ?: (view.context as? Activity)?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            val lightNav = controller?.isAppearanceLightNavigationBars
            if (scanning && controller != null) controller.isAppearanceLightNavigationBars = false
            onDispose {
                if (controller != null && lightNav != null) controller.isAppearanceLightNavigationBars = lightNav
            }
        }
    }

    SharedQrScanScreen(
        state = state,
        accountLabel = accountLabel,
        cameraPreview = { modifier, onResult, _ ->
            QrScannerView(modifier = modifier, onResult = onResult)
        },
        onCode = ::onDecoded,
        onConfirm = ::runAuthorize,
        onRescan = { state = QrScanUiState.Scanning },
        onDone = onBack,
        onBack = onBack,
        onRequestPermission = { permissionLauncher.launch(Manifest.permission.CAMERA) },
    )
}
