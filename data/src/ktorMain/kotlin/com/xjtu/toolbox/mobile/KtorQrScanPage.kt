package com.xjtu.toolbox.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.library.parseLibrarySeatQr
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.qrlogin.QrScanUiState
import com.xjtu.toolbox.qrlogin.SharedQrScanScreen
import com.xjtu.toolbox.qrlogin.formatQrAccountLabel
import com.xjtu.toolbox.qrlogin.toQrScanError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 移动端 / Ktor 扫一扫页：统一身份认证电脑端登录码，或图书馆桌面座位码。
 * 界面与状态机复用 [SharedQrScanScreen]，相机授权、预览和系统栏外观交给 [context.platform.qrCamera]。
 */
@Composable
internal fun KtorQrScanPage(context: KtorPageContext) {
    val camera = context.platform.qrCamera
    val workspace = context.workspace
    val scope = rememberCoroutineScope()
    val dataStrings = DataStrings.current
    val networkStrings = NetworkStrings.current

    val accountLabel = remember(workspace.nickname, workspace.accountId, context.isDemo) {
        if (context.isDemo) null else formatQrAccountLabel(workspace.nickname, workspace.accountId)
    }

    var state by remember { mutableStateOf<QrScanUiState>(QrScanUiState.NeedPermission) }

    if (state is QrScanUiState.NeedPermission) {
        camera.RequestPermission { granted ->
            if (state is QrScanUiState.NeedPermission) {
                state = if (granted) QrScanUiState.Scanning else QrScanUiState.PermissionDenied
            }
        }
    }

    fun onDecoded(scanned: String) {
        if (state !is QrScanUiState.Scanning) return

        parseLibrarySeatQr(scanned)?.let { qr ->
            state = QrScanUiState.Routing
            LibraryFocus.request(qr.focusTarget())
            val alreadyOnLibrary = context.navigator.backStack.dropLast(1).lastOrNull() == AppRoute.Library
            context.back()
            if (!alreadyOnLibrary) context.open(AppRoute.Library)
            return
        }

        if (!CasQrLogin.isXjtuQrLogin(scanned)) {
            state = QrScanUiState.Error(
                message = dataStrings.ktorQrUnrecognized,
                canRescan = true,
                title = dataStrings.ktorQrUnrecognizedTitle,
            )
            return
        }

        if (context.isDemo) {
            state = QrScanUiState.Error(
                message = dataStrings.ktorQrDemoUnsupported,
                canRescan = true,
                title = dataStrings.ktorQrCannotLogin,
            )
            return
        }

        if (!workspace.isCurrent()) {
            state = QrScanUiState.Error(
                message = dataStrings.ktorAccountSwitched,
                canRescan = false,
                title = dataStrings.ktorQrCannotLogin,
            )
            return
        }

        state = QrScanUiState.Notifying(scanned)
        scope.launch {
            val result = try {
                CasQrLogin.markScanned(
                    workspace.accounts.qrTransport(workspace.epoch, workspace.accountId),
                    scanned,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CasQrLogin.Result.Failed(context.platform.errorMessage(e, dataStrings.ktorActionFailedRetry))
            }
            state = when (result) {
                is CasQrLogin.Result.Scanned -> QrScanUiState.Confirm(result)
                else -> result.toQrScanError(dataStrings.ktorQrActionIncomplete)
            }
        }
    }

    fun runAuthorize(scan: CasQrLogin.Result.Scanned) {
        if (state !is QrScanUiState.Confirm) return
        if (context.isDemo || !workspace.isCurrent()) {
            state = QrScanUiState.Error(
                message = if (context.isDemo) dataStrings.ktorQrDemoUnsupported else dataStrings.ktorAccountSwitched,
                canRescan = context.isDemo,
                title = dataStrings.ktorQrCannotLogin,
            )
            return
        }
        state = QrScanUiState.Authorizing
        scope.launch {
            val result = try {
                scan.confirm()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CasQrLogin.Result.Failed(context.platform.errorMessage(e, dataStrings.ktorActionFailedRetry))
            }
            state = when (result) {
                is CasQrLogin.Result.Success -> QrScanUiState.Success
                else -> result.toQrScanError(dataStrings.ktorQrActionIncomplete)
            }
        }
    }

    camera.NavigationAppearance(state is QrScanUiState.Scanning)

    SharedQrScanScreen(
        state = state,
        accountLabel = accountLabel,
        cameraPreview = { modifier, onResult, onFailure ->
            camera.Preview(
                modifier = modifier,
                onResult = onResult,
                onFailure = { onFailure(dataStrings.ktorCameraPermissionRetry) },
            )
        },
        onCode = ::onDecoded,
        onConfirm = ::runAuthorize,
        onRescan = {
            val current = state
            state = if (current is QrScanUiState.Error && current.recheckPermission) {
                QrScanUiState.NeedPermission
            } else {
                QrScanUiState.Scanning
            }
        },
        onDone = context.back,
        onBack = context.back,
        onCameraFailure = {
            if (state is QrScanUiState.Scanning) {
                state = QrScanUiState.Error(
                    message = dataStrings.ktorCameraPermissionRetry,
                    canRescan = true,
                    title = dataStrings.ktorCameraOpenFailed,
                    recheckPermission = true,
                )
            }
        },
        onRequestPermission = { state = QrScanUiState.NeedPermission },
        showRequestingCamera = true,
        confirmDescription = dataStrings.ktorQrConfirmLoginDesc(networkStrings.qrLoginAction),
    )
}
