package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.casQrTransport
import com.xjtu.toolbox.ios.l10n.IosStrings
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.library.parseLibrarySeatQr
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.qrlogin.QrScanUiState
import com.xjtu.toolbox.qrlogin.SharedQrScanScreen
import com.xjtu.toolbox.qrlogin.formatQrAccountLabel
import com.xjtu.toolbox.qrlogin.toQrScanError
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.launch

private val LOGIN_HOST = CasQrLogin.ORIGIN.removePrefix("https://")

/** 从首页等处打开的扫一扫。从「我的」右上角进来的是外壳里长出来的一层，内容同一份。 */
@Composable
internal fun IosQrScanPage(context: IosPageContext) = IosScanScreen(context, context.back) { seat ->
    LibraryFocus.request(seat.focusTarget())
    // 先把扫一扫退掉，从图书馆返回时不会又回到相机
    context.back()
    context.open(AppRoute.Library)
}

/**
 * 扫一扫：电脑端的统一身份认证登录码，或图书馆桌面上的座位码。
 * 座位码只认出来，交给图书馆页定位，预约仍要在那边手动确认。
 */
@Composable
internal fun IosScanScreen(context: IosPageContext, onBack: () -> Unit, onSeat: (LibrarySeatQr) -> Unit) {
    val session = context.session
    // 换了账号就从头来，旧账号扫到一半的授权不能接着用
    key(session) {
        ScanContent(
            session = session,
            accountLabel = remember { accountLabel(context) },
            onBack = onBack,
            onSeat = onSeat,
        )
    }
}

/** 确认页上要写清是哪个账号：昵称和学号都有就都写。 */
private fun accountLabel(context: IosPageContext): String? {
    val account = context.workspace.accounts.current().active?.takeIf { it.accountId == context.session?.accountId } ?: return null
    return formatQrAccountLabel(account.nickname, account.accountId)
}

@Composable
private fun ScanContent(
    session: IosCampusSession?,
    accountLabel: String?,
    onBack: () -> Unit,
    onSeat: (LibrarySeatQr) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val iosStrings = IosStrings.current
    var state by remember { mutableStateOf<QrScanUiState>(QrScanUiState.NeedPermission) }

    LaunchedEffect(Unit) {
        state = if (IosCameraAccess.request()) QrScanUiState.Scanning else QrScanUiState.PermissionDenied
    }

    fun onDecoded(code: String) {
        if (state !is QrScanUiState.Scanning) return
        val seat = parseLibrarySeatQr(code)
        when {
            seat != null -> onSeat(seat)
            !CasQrLogin.isXjtuQrLogin(code) -> {
                state = QrScanUiState.Error(
                    message = iosStrings.scanUnrecognizedQr,
                    canRescan = true,
                    title = iosStrings.scanUnrecognizedTitle,
                )
            }
            session == null -> {
                state = QrScanUiState.Error(
                    message = iosStrings.commonNotSignedInCampus,
                    canRescan = false,
                )
            }
            else -> {
                state = QrScanUiState.Notifying(code)
                scope.launch {
                    state = when (val result = CasQrLogin.markScanned(session.casQrTransport(), code)) {
                        is CasQrLogin.Result.Scanned -> QrScanUiState.Confirm(result)
                        else -> result.toQrScanError(iosStrings.scanNotCompleted)
                    }
                }
            }
        }
    }

    // 只有「确认登录」按钮会走到这里
    fun authorize(scan: CasQrLogin.Result.Scanned) {
        val current = state as? QrScanUiState.Confirm ?: return
        if (current.scan !== scan) return
        state = QrScanUiState.Authorizing
        scope.launch {
            val result = scan.confirm()
            state = if (result == CasQrLogin.Result.Success) {
                QrScanUiState.Success
            } else {
                result.toQrScanError(iosStrings.scanNotCompleted)
            }
        }
    }

    SharedQrScanScreen(
        state = state,
        accountLabel = accountLabel,
        cameraPreview = { modifier, onResult, onFailure ->
            IosQrCamera.Preview(
                modifier = modifier,
                onResult = onResult,
                onFailure = { onFailure(iosStrings.scanCameraRetry) },
            )
        },
        onCode = ::onDecoded,
        onConfirm = ::authorize,
        onRescan = { state = QrScanUiState.Scanning },
        onDone = onBack,
        onBack = onBack,
        onCameraFailure = {
            state = QrScanUiState.Error(
                message = iosStrings.scanCameraRetry,
                canRescan = true,
                title = iosStrings.scanCameraOpenFailed,
            )
        },
        permissionFallback = {
            Text(
                iosStrings.scanNeedCameraTitle,
                fontWeight = FontWeight.Bold,
                color = DzhzTheme.colors.ink,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                iosStrings.cameraPermissionSettings,
                textAlign = TextAlign.Center,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.padding(top = 8.dp),
            )
            Spacer(Modifier.height(20.dp))
            PillButton(
                text = iosStrings.commonOpenSettings,
                onClick = IosCameraAccess::openSettings,
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
            Spacer(Modifier.height(8.dp))
            TextLink(text = iosStrings.commonBack, onClick = onBack)
        },
        wrapInOverlay = false,
        confirmDescription = iosStrings.scanConfirmLoginDetail(LOGIN_HOST),
    )
}
