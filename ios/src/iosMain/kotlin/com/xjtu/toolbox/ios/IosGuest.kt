package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.AccountManagerScreen
import com.xjtu.toolbox.account.ProfileLoginState
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginScreen
import com.xjtu.toolbox.auth.LoginUiState
import com.xjtu.toolbox.auth.PasswordInvalidatedException
import com.xjtu.toolbox.campus.IosAccounts
import com.xjtu.toolbox.demo.DemoAccountSettings
import com.xjtu.toolbox.demo.accounts
import com.xjtu.toolbox.demo.rememberGuestSettingsHost
import com.xjtu.toolbox.demo.withDeveloperOptions
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.settings.SettingsScreen
import io.github.dzhz.ui.controls.TextLink
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 没登录时：登录页、设置、已保存的账号，外加不联网的演示账号。 */
@Composable
internal fun IosGuest(accounts: IosAccounts, options: DemoAccountSettings, onAppearanceChanged: () -> Unit) {
    var page by remember { mutableStateOf<AppRoute?>(null) }
    var settingsFromAccounts by remember { mutableStateOf(false) }
    val back = { page = if (page == AppRoute.Settings && settingsFromAccounts) AppRoute.Accounts else null }
    BackHandler(enabled = page != null, onBack = back)
    when (page) {
        AppRoute.Settings -> SettingsScreen(
            store = iosSettings,
            host = rememberGuestSettingsHost(
                "v$IOS_VERSION (iOS)",
                onAppearanceChanged,
                // 登录前也能先把存档恢复回来
                dataPrivacySection = remember { { IosDataPrivacySection(null, onAppearanceChanged) } },
            ).withDeveloperOptions(options),
            onBack = back,
        )
        AppRoute.Accounts -> {
            val state by accounts.changes.collectAsState(accounts.current())
            AccountManagerScreen(
                accountManager = remember(accounts, options) { options.accounts(accounts) },
                activeAccountId = null,
                accountsRevision = state to options.added,
                onOpenSettings = {
                    settingsFromAccounts = true
                    page = AppRoute.Settings
                },
                onBack = back,
            )
        }
        else -> IosLogin(accounts, options) {
            settingsFromAccounts = false
            page = it
        }
    }
}

@Composable
private fun IosLogin(accounts: IosAccounts, options: DemoAccountSettings, open: (AppRoute) -> Unit) {
    val scope = rememberCoroutineScope()
    val login = remember { ProfileLoginState() }
    var username by remember { mutableStateOf("") }
    // 只留在内存里，登录成功后这一页就没了
    var password by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(AccountType.UNDERGRADUATE) }
    val failure = login.error
    Box(Modifier.fillMaxSize()) {
        LoginScreen(
            title = IosStrings.current.commonAppName,
            subtitle = IosStrings.current.guestSubtitle,
            username = username,
            onUsernameChange = {
                username = it
                login.error = null
            },
            password = password,
            onPasswordChange = {
                password = it
                login.error = null
            },
            state = when {
                login.busy -> LoginUiState.Submitting
                failure != null -> LoginUiState.Failed(failure)
                else -> LoginUiState.Idle
            },
            // 点一次发一次；失败停在这里，由用户决定要不要再点
            onSubmit = {
                login.submit(scope, enabled = true, rejected = { it is PasswordInvalidatedException }) {
                    accounts.login(username, password, type)
                }
            },
            accountType = type,
            onAccountTypeChange = { type = it },
            onOpenSettings = { open(AppRoute.Settings) },
            onOpenAccounts = { open(AppRoute.Accounts) },
        )
        TextLink(
            text = IosStrings.current.guestEnterDemo,
            onClick = { if (!options.add() || !options.select()) showFailure(IosStrings.current.commonSaveFailedRetry) },
            enabled = !login.busy,
            modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
        )
    }
}
