package com.xjtu.toolbox.auth

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.LoadingArc
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.UiText
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.rememberOverlayHost
import kotlinx.coroutines.CancellationException

/**
 * MFA 短信验证弹窗，挂在 [MfaDialogSource.activeMfaRequest] 上。
 *
 * 只在 NavHost 外层挂**一次**，覆盖所有页面（Overlay* 只能渲染在页面自己的 Scaffold 里，从子页面触发的重认证弹不出框）。
 * 画在哪，弹出那一刻定下：
 * - 平时画在主窗口根部的同窗口覆盖层里（[RoundDialog]，层级压在别的同窗口浮层上面），不另开窗口；
 * - 弹出那一刻主窗口没有焦点——上面盖着别的独立窗口（还没迁到覆盖层的 WindowDialog / WindowBottomSheet、
 *   获取焦点的 Popup），或者 App 在后台——就用自带窗口的 [WindowDialog]：覆盖层在主窗口里，
 *   画在那些窗口下面会被挡住。独立窗口一出现主窗口就失焦，所以「主窗口有没有焦点」就是「有没有别的窗口盖着」。
 *
 * 挂载期间向 [MfaDialogSource] 登记为宿主；没有任何宿主时（Activity 已销毁、纯后台）
 * 会话层直接报错，不再占着登录锁空等。
 * 验证码被拒时弹窗保留并提示，由用户重输。
 */
@Composable
fun MfaDialogHost(sessionManager: MfaDialogSource?) {
    DisposableEffect(sessionManager) {
        val detach = sessionManager?.attachMfaHost()
        onDispose { detach?.invoke() }
    }
    val sessionMfaState = sessionManager?.activeMfaRequest?.collectAsStateWithLifecycle()
    val host = rememberOverlayHost()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    sessionMfaState?.value?.let { req ->
        // 弹出那一刻定下画在哪（之后主窗口失焦 / 回焦都不换，免得输到一半整框换个窗口重来）
        val inWindow = remember(req) { host != null && windowFocused }
        var phone by remember(req) { mutableStateOf("") }
        var codeInput by remember(req) { mutableStateOf("") }
        var sending by remember(req) { mutableStateOf(false) }
        var codeSent by remember(req) { mutableStateOf(false) }
        var verifying by remember(req) { mutableStateOf(false) }
        var err by remember(req) { mutableStateOf<UiText?>(null) }
        val rejections by req.rejections.collectAsStateWithLifecycle()
        LaunchedEffect(rejections) {
            if (rejections > 0) {
                verifying = false
                codeInput = ""
                err = UiText.dynamic { CoreStrings.of(it).mfaInvalidCode }
            }
        }
        LaunchedEffect(req) {
            sending = true
            try {
                phone = req.getPhoneNumber()
                codeSent = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                err = FriendlyError.uiText(e) { CoreStrings.of(it).mfaActionFetchPhone }
            }
            sending = false
        }
        val strings = CoreStrings.current
        val body: @Composable () -> Unit = {
            Column(
                Modifier.fillMaxWidth().imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    when {
                        phone.isNotEmpty() -> strings.mfaCodeSentTo(phone)
                        // 网页版不把手机号带到浏览器
                        codeSent -> strings.mfaCodeSentBound
                        else -> strings.mfaFetchingPhone
                    },
                    style = DzhzTheme.type.body,
                    color = DzhzTheme.colors.muted,
                )
                if (codeSent) {
                    TextField(
                        value = codeInput,
                        onValueChange = { codeInput = it.take(6); err = null },
                        label = strings.mfaCodeLabel,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                err?.let {
                    Text(it.resolve(), color = DzhzTheme.colors.danger, style = DzhzTheme.type.note)
                }
                if (codeSent) {
                    PillButton(
                        text = if (verifying) strings.mfaVerifying else strings.mfaVerifyAndSignIn,
                        onClick = {
                            if (codeInput.length != 6) {
                                err = UiText.dynamic { CoreStrings.of(it).mfaEnter6Digits }
                                return@PillButton
                            }
                            verifying = true; err = null
                            if (!req.submit(codeInput)) {
                                err = UiText.dynamic { CoreStrings.of(it).mfaSubmitFailed }
                                verifying = false
                            }
                        },
                        enabled = !verifying,
                        modifier = Modifier.fillMaxWidth(),
                        primary = true
                    )
                } else if (sending) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LoadingArc(size = 18.dp, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(strings.mfaPreparing, style = DzhzTheme.type.body)
                    }
                }
            }
        }
        val title = strings.mfaTitle
        val summary = strings.mfaSummary(req.siteName)
        if (inWindow) {
            RoundDialog(show = true, title = title, summary = summary, onDismissRequest = { req.cancel() }, zIndex = MfaZIndex, content = body)
        } else {
            RoundDialog(show = true, title = title, summary = summary, onDismissRequest = { req.cancel() }, content = body)
        }
    }
}

/** 两步验证压在别的同窗口浮层（详情弹层、对话框、菜单）上面：它可能在那些浮层里的操作触发重新登录时弹出来。 */
private const val MfaZIndex = 100f
