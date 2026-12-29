package com.xjtu.toolbox.auth

import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.glass.tabContentBottomPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.github.dzhz.ui.platform.sensitive
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundDialog

/** 共享的登录屏。 */
@Composable
fun LoginScreen(
    title: String,
    subtitle: String,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    state: LoginUiState,
    onSubmit: () -> Unit,
    footer: String? = null,
    /** 身份（本科 / 研究生）：给了 [onAccountTypeChange] 才画选择条。 */
    accountType: AccountType = AccountType.UNDERGRADUATE,
    onAccountTypeChange: ((AccountType) -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onOpenAccounts: (() -> Unit)? = null,
) {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    val cs = DzhzTheme.colors
    val busy = state is LoginUiState.Submitting
    // 空输入按不住按钮只是省一次必然失败的往返；真正的判据在宿主（它还要判断 service 的冷却/熔断）
    val canSubmit = !busy && username.isNotBlank() && password.isNotEmpty()

    Box(
        modifier = Modifier.fillMaxSize().background(cs.page).imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 竖屏手机上占满、桌面窗口里限宽 —— 桌面窗口比手机宽得多，不限宽输入框会拉成一条线
                .widthIn(max = 420.dp)
                .verticalScroll(rememberScrollState()).tabContentBottomPadding()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = cs.ink, fontSize = TextSizes.Large, fontWeight = FontWeight.Bold)
            Text(
                subtitle,
                color = cs.muted,
                style = DzhzTheme.type.small,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))

            onAccountTypeChange?.let { onChange ->
                val types = listOf(AccountType.UNDERGRADUATE, AccountType.POSTGRADUATE)
                io.github.dzhz.ui.controls.AppSegmentedTabs(
                    tabs = listOf(strings.accountTypeUndergraduate, strings.accountTypePostgraduate),
                    selectedTabIndex = types.indexOf(accountType).coerceAtLeast(0),
                    onTabSelected = { if (!busy) onChange(types[it]) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            TextField(
                value = username,
                onValueChange = onUsernameChange,
                label = strings.fieldUsernameLabel,
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            TextField(
                value = password,
                onValueChange = onPasswordChange,
                label = strings.fieldPasswordLabel,
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().sensitive(),
            )

            (state as? LoginUiState.Failed)?.let { failed ->
                Text(
                    failed.message,
                    color = cs.danger,
                    style = DzhzTheme.type.note,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            PillButton(
                strings.loginButton, onSubmit, Modifier.fillMaxWidth(), enabled = busy || canSubmit, primary = true,
                // 文案要说明「可能正在等短信验证码」：MFA 是弹窗，但用户可能没立刻看到
                phase = if (busy) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.loginBusy,
            )

            if (onOpenSettings != null || onOpenAccounts != null) Row {
                onOpenSettings?.let { TextLink(text = commonStrings.settings, onClick = it, enabled = !busy, contentPadding = TextLinkDefaults.TouchPadding) }
                onOpenAccounts?.let { TextLink(text = strings.title, onClick = it, enabled = !busy, contentPadding = TextLinkDefaults.TouchPadding) }
            }

            footer?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    it,
                    color = cs.muted,
                    style = DzhzTheme.type.note,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 登录屏的状态。 */
sealed interface LoginUiState {
    /** 尚未提交（首次进入、或用户改过输入）。 */
    data object Idle : LoginUiState

    /** 正在提交（含 CAS 往返、可能的短信二验等待）。 */
    data object Submitting : LoginUiState

    /** 上一次提交失败。[message] 是给用户看的中文短句，不得含学号/姓名。 */
    data class Failed(val message: String) : LoginUiState
}

/** 共享的短信验证码弹窗（两步验证 / MFA）。 */
@Composable
fun MfaCodeDialog(
    siteName: String,
    phone: String?,
    error: String?,
    /** 第几次尝试。 */
    attempt: Int = 0,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val strings = AccountStrings.current
    val commonStrings = CommonStrings.current
    // 键里带 attempt：被拒一次就换一把 key，输入框自然回到空（用户不用自己删掉旧码）
    var code by remember(siteName, attempt) { mutableStateOf("") }
    var localError by remember(siteName, attempt) { mutableStateOf(false) }

    RoundDialog(
        show = true,
        title = strings.mfaTitle,
        summary = strings.mfaSummary(siteName),
        onDismissRequest = onCancel,
    ) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Text(
                phone?.let { strings.mfaCodeSent(it) } ?: strings.mfaFetchingPhone,
                color = DzhzTheme.colors.muted,
                style = DzhzTheme.type.body,
            )
            Spacer(Modifier.height(12.dp))
            TextField(
                value = code,
                onValueChange = { code = it.filter { c -> c.isDigit() }.take(6); localError = false },
                label = strings.mfaCodeLabel,
                singleLine = true,
                enabled = phone != null,
                modifier = Modifier.fillMaxWidth(),
            )
            (if (localError) strings.mfaErrorInvalidCode else error)?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = DzhzTheme.colors.danger, style = DzhzTheme.type.note)
            }
            Spacer(Modifier.height(16.dp))
            Row {
                PillButton(text = commonStrings.cancel, onClick = onCancel, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                PillButton(
                    text = strings.mfaConfirmButton,
                    onClick = {
                        if (code.length != 6) localError = true else onSubmit(code)
                    },
                    enabled = phone != null && code.length == 6,
                    primary = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
