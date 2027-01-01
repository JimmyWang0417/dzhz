package com.xjtu.toolbox.qrlogin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.library.parseLibrarySeatQr
import com.xjtu.toolbox.platform.PermissionResult
import com.xjtu.toolbox.platform.rememberPermissionGate
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.NamePlate
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.glass.GlassPageTopAppBar
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.media.ScanFrame
import io.github.dzhz.ui.motion.DrawCheckmark
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed interface ScanStep {
    data object Scanning : ScanStep
    data object Notifying : ScanStep
    class Confirm(val scan: CasQrLogin.Result.Scanned) : ScanStep
    data object Authorizing : ScanStep
    data object Success : ScanStep
    class Failed(
        val message: String,
        val title: String = CoreStrings.current.scanCannotLogin,
        val canRescan: Boolean = true,
    ) : ScanStep
}

private val LOGIN_HOST = CasQrLogin.ORIGIN.removePrefix("https://")

/**
 * 扫一扫：电脑端的统一身份认证登录码，或图书馆桌面上的座位码。
 * 座位码只认出来，经 [onSeat] 交给图书馆页定位，预约仍要在那边手动确认。
 *
 * [account] 换了就从头来，旧账号扫到一半的授权不能接着用；[accountLabel] 写在确认页上，让人看清用的是哪个账号。
 * [transport] 在扫到登录码时取，没登录返回 null。
 */
@Composable
fun QrScanScreen(
    camera: QrCamera,
    account: Any?,
    accountLabel: String?,
    transport: () -> CasQrLogin.Transport?,
    onBack: () -> Unit,
    onSeat: (LibrarySeatQr) -> Unit,
) = key(account) { ScanContent(camera, accountLabel, transport, onBack, onSeat) }

@Composable
private fun ScanContent(
    camera: QrCamera,
    accountLabel: String?,
    transport: () -> CasQrLogin.Transport?,
    onBack: () -> Unit,
    onSeat: (LibrarySeatQr) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val gate = rememberPermissionGate(camera.permission)
    LaunchedEffect(gate) { if (gate.result == null) gate.ask() }
    var step by remember { mutableStateOf<ScanStep>(ScanStep.Scanning) }

    fun failureOf(result: CasQrLogin.Result) = ScanStep.Failed(
        when (result) {
            is CasQrLogin.Result.Invalid -> result.reason
            is CasQrLogin.Result.Expired -> result.detail
            is CasQrLogin.Result.Failed -> result.detail
            else -> CoreStrings.current.scanNotCompleted
        },
    )

    fun onDecoded(code: String) {
        if (step != ScanStep.Scanning) return
        parseLibrarySeatQr(code)?.let { return onSeat(it) }
        if (!CasQrLogin.isXjtuQrLogin(code)) {
            step = ScanStep.Failed(CoreStrings.current.scanUnrecognizedQr, CoreStrings.current.scanUnrecognizedTitle)
            return
        }
        val login = transport()
        if (login == null) {
            step = ScanStep.Failed(CoreStrings.current.scanNotSignedIn, canRescan = false)
            return
        }
        step = ScanStep.Notifying
        scope.launch {
            step = when (val result = CasQrLogin.markScanned(login, code)) {
                is CasQrLogin.Result.Scanned -> ScanStep.Confirm(result)
                else -> failureOf(result)
            }
        }
    }

    // 只有「确认登录」按钮会走到这里
    fun authorize(confirm: ScanStep.Confirm) {
        if (step !== confirm) return
        step = ScanStep.Authorizing
        scope.launch {
            val result = confirm.scan.confirm()
            step = if (result == CasQrLogin.Result.Success) ScanStep.Success else failureOf(result)
        }
    }

    val scanning = gate.result == PermissionResult.Granted && step == ScanStep.Scanning
    camera.NavigationAppearance(scanning)
    Box(Modifier.fillMaxSize().background(if (scanning) Color.Black else DzhzTheme.colors.card)) {
        // 取景画面铺到屏幕底边，顶部被标题栏盖住
        if (scanning) {
            camera.Preview(Modifier.fillMaxSize(), ::onDecoded) {
                step = ScanStep.Failed(CoreStrings.current.scanCameraRetry, CoreStrings.current.scanCameraOpenFailed)
            }
            ScanFrame(hint = CoreStrings.current.scanHint)
        }
        Column(Modifier.fillMaxSize()) {
            // 标题栏自己让开状态栏，这层底色把状态栏那一段补上，取景画面不会透出来
            Box(Modifier.fillMaxWidth().background(DzhzTheme.colors.card)) {
                GlassPageTopAppBar(
                    title = CoreStrings.current.scanTitle,
                    color = DzhzTheme.colors.card,
                    titleColor = DzhzTheme.colors.ink,
                    pinned = true,
                    navigationIcon = {
                        GlassToolbarActionButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = CommonStrings.current.back,
                                tint = DzhzTheme.colors.ink,
                            )
                        }
                    },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) {
                when {
                    scanning || gate.result == null -> Unit
                    gate.result != PermissionResult.Granted -> ScanCard {
                        ErrorState(
                            CoreStrings.current.scanCameraPermission,
                            title = CoreStrings.current.scanCameraPermissionTitle,
                            compact = true,
                            secondaryAction = {
                                DialogButtons(gate.resolveText, gate::resolve, cancel = CommonStrings.current.back, onCancel = onBack)
                            },
                        )
                    }
                    else -> StepCard(step, accountLabel, onBack, onRescan = { step = ScanStep.Scanning }, onConfirm = ::authorize)
                }
            }
        }
    }
}

@Composable
private fun StepCard(
    step: ScanStep,
    accountLabel: String?,
    onBack: () -> Unit,
    onRescan: () -> Unit,
    onConfirm: (ScanStep.Confirm) -> Unit,
) = ScanCard {
    when (step) {
        ScanStep.Scanning -> Unit
        ScanStep.Notifying -> LoadingState(CoreStrings.current.scanNotifyingPc, compact = true)
        ScanStep.Authorizing -> LoadingState(CoreStrings.current.scanAuthorizing, compact = true)
        is ScanStep.Confirm -> {
            Icon(Icons.Filled.QrCodeScanner, contentDescription = null, tint = DzhzTheme.colors.accent, modifier = Modifier.size(56.dp))
            ScanTitle(CoreStrings.current.scanConfirmLogin)
            ScanDetail(CoreStrings.current.scanConfirmLoginDetail(LOGIN_HOST))
            accountLabel?.let {
                Spacer(Modifier.height(12.dp))
                NamePlate(it)
            }
            Spacer(Modifier.height(20.dp))
            PillButton(CoreStrings.current.scanConfirmLogin, onClick = { onConfirm(step) }, modifier = Modifier.fillMaxWidth(), primary = true)
            Spacer(Modifier.height(8.dp))
            PillButton(CommonStrings.current.cancel, onClick = onRescan, modifier = Modifier.fillMaxWidth())
        }
        ScanStep.Success -> {
            // 已经没有别的事可做，让它自己收起来；按钮留给手快的人
            LaunchedEffect(Unit) {
                delay(1600)
                onBack()
            }
            DrawCheckmark(size = 72.dp)
            ScanTitle(CoreStrings.current.scanLoginSuccess, Modifier.enterOnce())
            ScanDetail(CoreStrings.current.scanLoginSuccessDetail, Modifier.enterOnce())
            Spacer(Modifier.height(20.dp))
            PillButton(CoreStrings.current.scanDone, onClick = onBack, modifier = Modifier.fillMaxWidth(), primary = true)
        }
        is ScanStep.Failed -> ErrorState(step.message, title = step.title, compact = true, secondaryAction = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(CommonStrings.current.back, onBack, Modifier.weight(1f))
                if (step.canRescan) PillButton(CoreStrings.current.scanRescan, onRescan, Modifier.weight(1f), primary = true)
            }
        })
    }
}

@Composable
private fun ScanCard(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        SolidCard(Modifier.fillMaxWidth(), color = DzhzTheme.colors.page) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }
    }
}

@Composable
private fun ScanTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, fontWeight = FontWeight.Bold, color = DzhzTheme.colors.ink, modifier = modifier.padding(top = 16.dp))

@Composable
private fun ScanDetail(text: String, modifier: Modifier = Modifier) =
    Text(text, textAlign = TextAlign.Center, color = DzhzTheme.colors.muted, modifier = modifier.padding(top = 8.dp))
