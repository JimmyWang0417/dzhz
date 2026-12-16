package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.account.ProfileLoginCard
import com.xjtu.toolbox.account.ProfileLoginFields
import com.xjtu.toolbox.account.PROFILE_LOGIN_PRIVACY_NOTE
import com.xjtu.toolbox.account.PROFILE_LOGOUT_SUMMARY
import com.xjtu.toolbox.account.ProfileMenuColors
import com.xjtu.toolbox.account.ProfileTabAccount
import com.xjtu.toolbox.account.ProfileTabContent
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior

private val profileMenuColors = ProfileMenuColors(
    teal = SettingsColors.Teal, blue = SettingsColors.Blue,
    indigo = SettingsColors.Indigo, orange = SettingsColors.Orange,
)

@Composable
internal fun PhoneProfile(
    account: ProfileTabAccount?,
    busy: Boolean,
    onNavigate: (AppRoute) -> Unit,
    onLogin: (String, String) -> Unit,
    onLogout: () -> Unit,
    scrollBehavior: CouiTopBarScrollBehavior?,
    contentTopPadding: Dp,
    extraBottomPadding: Dp,
    loginError: String?,
    onLoginErrorChange: (String?) -> Unit,
    onRetryStorage: (() -> Unit)?,
    loginStage: String = "认证中…",
    loginProgress: Float = 0.1f,
    privacyNote: String = PROFILE_LOGIN_PRIVACY_NOTE,
    logoutSummary: String = PROFILE_LOGOUT_SUMMARY,
) {
    val loginFields = remember { ProfileLoginFields() }
    ProfileTabContent(
        account = account,
        colors = profileMenuColors,
        onNavigate = onNavigate,
        showStudentInfo = false,
        showPlugins = false,
        onLogout = onLogout,
        logoutSummary = logoutSummary,
        feedbackSummary = "前往 GitHub 查看或提交问题",
        scrollBehavior = scrollBehavior,
        contentTopPadding = contentTopPadding,
        extraBottomPadding = extraBottomPadding,
    ) { modifier ->
        ProfileLoginCard(
            modifier = modifier,
            fields = loginFields,
            isLoggingIn = busy,
            loginStage = loginStage,
            loginProgress = loginProgress,
            loginError = loginError,
            onLoginErrorChange = onLoginErrorChange,
            onLogin = onLogin,
            privacyNote = privacyNote,
            onRetryStorage = onRetryStorage,
        )
    }
}
