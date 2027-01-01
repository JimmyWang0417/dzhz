package com.xjtu.toolbox.qrlogin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.NamePlate
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.ThemedLoader
import io.github.dzhz.ui.glass.GlassPageTopAppBar
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.media.ScanFrame
import io.github.dzhz.ui.motion.DrawCheckmark
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.FullScreenOverlay
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.delay

/** 跨平台扫一扫页面的统一状态机（对齐 Android `QrLoginScreen`）。 */
sealed interface QrScanUiState {
    data object NeedPermission : QrScanUiState
    data object PermissionDenied : QrScanUiState
    data object Scanning : QrScanUiState
    data object Routing : QrScanUiState
    data class Notifying(val scanned: String) : QrScanUiState
    data class Confirm(val scan: CasQrLogin.Result.Scanned) : QrScanUiState
    data object Authorizing : QrScanUiState
    data object Success : QrScanUiState
    data class Error(
        val message: String,
        val canRescan: Boolean,
        val title: String? = null,
        val recheckPermission: Boolean = false,
    ) : QrScanUiState
}

/** 确认页展示的账号标签：昵称优先，都有则拼接「昵称 · 学号」。 */
fun formatQrAccountLabel(nickname: String?, accountId: String?): String? {
    val nick = nickname?.takeIf { it.isNotBlank() }
    val user = accountId?.takeIf { it.isNotBlank() }
    return when {
        nick != null && user != null -> "$nick · $user"
        else -> nick ?: user
    }
}

/** 将 [CasQrLogin.Result] 的失败分支映射为统一的错误状态。 */
fun CasQrLogin.Result.toQrScanError(fallbackMessage: String): QrScanUiState.Error = when (this) {
    is CasQrLogin.Result.Invalid -> QrScanUiState.Error(reason, canRescan = true)
    is CasQrLogin.Result.Expired -> QrScanUiState.Error(detail, canRescan = true)
    is CasQrLogin.Result.Failed -> QrScanUiState.Error(detail, canRescan = true)
    else -> QrScanUiState.Error(fallbackMessage, canRescan = true)
}

/**
 * 统一身份认证扫码登录 / 图书馆座位码的跨平台扫一扫页面。
 * 视觉与交互以 Android `QrLoginScreen` 为基准；相机权限、取景预览与系统栏外观由各端通过槽位注入。
 */
@Composable
fun SharedQrScanScreen(
    state: QrScanUiState,
    accountLabel: String?,
    cameraPreview: @Composable (
        modifier: Modifier,
        onCode: (String) -> Unit,
        onFailure: (String) -> Unit,
    ) -> Unit,
    onCode: (String) -> Unit,
    onConfirm: (CasQrLogin.Result.Scanned) -> Unit,
    onRescan: () -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onCameraFailure: ((String) -> Unit)? = null,
    onRequestPermission: (() -> Unit)? = null,
    permissionFallback: (@Composable ColumnScope.() -> Unit)? = null,
    showRequestingCamera: Boolean = false,
    wrapInOverlay: Boolean = true,
    confirmDescription: String? = null,
) {
    val content: @Composable () -> Unit = {
        SharedQrScanContent(
            state = state,
            accountLabel = accountLabel,
            cameraPreview = cameraPreview,
            onCode = onCode,
            onConfirm = onConfirm,
            onRescan = onRescan,
            onDone = onDone,
            onBack = onBack,
            modifier = modifier,
            onCameraFailure = onCameraFailure,
            onRequestPermission = onRequestPermission,
            permissionFallback = permissionFallback,
            showRequestingCamera = showRequestingCamera,
            confirmDescription = confirmDescription,
        )
    }
    if (wrapInOverlay) {
        FullScreenOverlay { content() }
    } else {
        content()
    }
}

@Composable
private fun SharedQrScanContent(
    state: QrScanUiState,
    accountLabel: String?,
    cameraPreview: @Composable (
        modifier: Modifier,
        onCode: (String) -> Unit,
        onFailure: (String) -> Unit,
    ) -> Unit,
    onCode: (String) -> Unit,
    onConfirm: (CasQrLogin.Result.Scanned) -> Unit,
    onRescan: () -> Unit,
    onDone: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
    onCameraFailure: ((String) -> Unit)?,
    onRequestPermission: (() -> Unit)?,
    permissionFallback: (@Composable ColumnScope.() -> Unit)?,
    showRequestingCamera: Boolean,
    confirmDescription: String?,
) {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    val currentOnDone by rememberUpdatedState(onDone)
    val scanning = state is QrScanUiState.Scanning

    Box(
        modifier
            .fillMaxSize()
            .background(if (scanning) Color.Black else DzhzTheme.colors.card),
    ) {
        // 取景画面铺到屏幕底边（小白条后面也是），顶部被实色标题栏盖住。
        if (scanning) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                cameraPreview(
                    Modifier.fillMaxSize(),
                    onCode,
                    { detail -> onCameraFailure?.invoke(detail) },
                )
                ScanFrame(hint = strings.qrScanHint)
            }
        }

        Column(Modifier.fillMaxSize()) {
            // 标题栏自己让开状态栏，外层底色补上状态栏那一段，取景画面不会透出来。
            Box(Modifier.fillMaxWidth().background(DzhzTheme.colors.card)) {
                GlassPageTopAppBar(
                    title = strings.qrScanTitle,
                    color = DzhzTheme.colors.card,
                    titleColor = DzhzTheme.colors.ink,
                    pinned = true,
                    navigationIcon = {
                        GlassToolbarActionButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = commonStrings.back,
                                tint = DzhzTheme.colors.ink,
                            )
                        }
                    },
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                when (state) {
                    is QrScanUiState.Scanning, is QrScanUiState.Routing -> Unit

                    is QrScanUiState.NeedPermission -> if (showRequestingCamera) {
                        QrCenterCard {
                            ThemedLoader()
                            Spacer(Modifier.height(16.dp))
                            Text(strings.qrScanRequestingCamera, color = DzhzTheme.colors.ink)
                        }
                    }

                    is QrScanUiState.PermissionDenied -> QrCenterCard {
                        if (permissionFallback != null) {
                            permissionFallback()
                        } else {
                            ErrorState(
                                message = strings.qrScanNeedCamera,
                                compact = true,
                                secondaryAction = {
                                    if (onRequestPermission != null) {
                                        DialogButtons(
                                            confirm = strings.qrScanReauthorize,
                                            onConfirm = onRequestPermission,
                                            cancel = commonStrings.back,
                                            onCancel = onBack,
                                        )
                                    } else {
                                        PillButton(
                                            text = commonStrings.back,
                                            onClick = onBack,
                                            modifier = Modifier.fillMaxWidth(),
                                            primary = true,
                                        )
                                    }
                                },
                            )
                        }
                    }

                    is QrScanUiState.Notifying -> QrCenterCard {
                        ThemedLoader()
                        Spacer(Modifier.height(16.dp))
                        Text(strings.qrScanNotifyingPc, color = DzhzTheme.colors.ink)
                    }

                    is QrScanUiState.Confirm -> QrCenterCard {
                        Icon(
                            Icons.Filled.QrCodeScanner,
                            contentDescription = null,
                            tint = DzhzTheme.colors.accent,
                            modifier = Modifier.size(56.dp),
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            strings.qrScanConfirmLogin,
                            fontWeight = FontWeight.Bold,
                            color = DzhzTheme.colors.ink,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            confirmDescription ?: strings.qrScanConfirmLoginDesc,
                            textAlign = TextAlign.Center,
                            color = DzhzTheme.colors.muted,
                        )
                        accountLabel?.let { label ->
                            Spacer(Modifier.height(12.dp))
                            NamePlate(label)
                        }
                        Spacer(Modifier.height(20.dp))
                        PillButton(
                            text = strings.qrScanConfirmLogin,
                            onClick = { onConfirm(state.scan) },
                            modifier = Modifier.fillMaxWidth(),
                            primary = true,
                        )
                        Spacer(Modifier.height(8.dp))
                        PillButton(
                            text = commonStrings.cancel,
                            onClick = onRescan,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is QrScanUiState.Authorizing -> QrCenterCard {
                        ThemedLoader()
                        Spacer(Modifier.height(16.dp))
                        Text(strings.qrScanAuthorizing, color = DzhzTheme.colors.ink)
                    }

                    is QrScanUiState.Success -> QrCenterCard {
                        LaunchedEffect(Unit) {
                            delay(1600)
                            currentOnDone()
                        }
                        DrawCheckmark(size = 72.dp)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            strings.qrScanLoginSuccess,
                            fontWeight = FontWeight.Bold,
                            color = DzhzTheme.colors.ink,
                            modifier = Modifier.enterOnce(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            strings.qrScanPcLoginDone,
                            color = DzhzTheme.colors.muted,
                            modifier = Modifier.enterOnce(),
                        )
                        Spacer(Modifier.height(20.dp))
                        PillButton(
                            text = strings.qrScanDone,
                            onClick = onDone,
                            modifier = Modifier.fillMaxWidth(),
                            primary = true,
                        )
                    }

                    is QrScanUiState.Error -> QrCenterCard {
                        ErrorState(
                            message = state.message,
                            title = state.title ?: strings.qrScanCannotLogin,
                            compact = true,
                            secondaryAction = {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    PillButton(commonStrings.back, onBack, Modifier.weight(1f))
                                    if (state.canRescan) {
                                        PillButton(
                                            text = strings.qrScanRescan,
                                            onClick = onRescan,
                                            modifier = Modifier.weight(1f),
                                            primary = true,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QrCenterCard(content: @Composable ColumnScope.() -> Unit) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        // 页面底色是 card，卡片再用默认色就几乎看不出边界。
        SolidCard(Modifier.fillMaxWidth(), color = DzhzTheme.colors.page) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                content = content,
            )
        }
    }
}
