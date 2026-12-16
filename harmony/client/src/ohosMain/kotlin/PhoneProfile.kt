package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.account.ProfileLoginCard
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

// A verified browser session provides no student profile or saved credentials.
private val teachingAccount = ProfileTabAccount(
    name = "交大人",
    subtitle = "教务已登录",
    accountSummary = "管理本次校园会话",
    downloadSummary = "打开系统下载目录中的文件",
)

@Composable
internal fun PhoneProfile(
    loggedIn: Boolean,
    busy: Boolean,
    onNavigate: (AppRoute) -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    scrollBehavior: CouiTopBarScrollBehavior?,
    contentTopPadding: Dp,
    extraBottomPadding: Dp,
) {
    ProfileTabContent(
        account = teachingAccount.takeIf { loggedIn },
        colors = profileMenuColors,
        onNavigate = onNavigate,
        showStudentInfo = false,
        showPlugins = false,
        onLogout = onLogout,
        logoutSummary = PHONE_LOGOUT_SUMMARY,
        feedbackSummary = "前往 GitHub 查看或提交问题",
        scrollBehavior = scrollBehavior,
        contentTopPadding = contentTopPadding,
        extraBottomPadding = extraBottomPadding,
    ) { modifier ->
        ProfileLoginCard(
            modifier = modifier,
            hint = "请在学校页面完成认证，再点「完成登录」",
            privacyNote = "密码仅在学校页面输入，应用不保存密码",
            isLoggingIn = busy,
            loginStage = "正在验证会话…",
            onLogin = onLogin,
        )
    }
}
