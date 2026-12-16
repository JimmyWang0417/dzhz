package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.account.AccountManagerScreen
import com.xjtu.toolbox.account.BrowserAccountSession
import com.xjtu.toolbox.nav.AppRoute

internal const val PHONE_LOGOUT_SUMMARY =
    "将退出所有校园网站，清除本次课表、当前账号的收件箱和待办，以及小岱的对话和配置。下载的文件和已同步到系统日历的课程会保留。"

internal fun accountService(site: AppRoute): String = when (site) {
    AppRoute.Accounts -> "教务"
    AppRoute.CampusCard -> "校园卡"
    AppRoute.Library -> "图书馆"
    is AppRoute.Lms -> "思源学堂"
    else -> error("不支持该服务的网页认证")
}

/** ArkWeb 持有会话。校方接口验证成功后，宿主才把站点加入 sessions。 */
@Composable
internal fun PhoneAccounts(
    site: AppRoute,
    sessions: List<AppRoute>,
    busy: Boolean,
    login: () -> Unit,
    logout: () -> Unit,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    website: () -> Unit,
) {
    AccountManagerScreen(
        accountManager = null,
        activeAccountId = null,
        canManageRealAccounts = false,
        onOpenSettings = onSettings.takeIf { AppRoute.Accounts !in sessions },
        browserSession = BrowserAccountSession(
            service = accountService(site),
            signedInServices = sessions.map(::accountService).distinct(),
            busy = busy,
            login = login,
            logout = logout,
            logoutSummary = PHONE_LOGOUT_SUMMARY,
            website = website,
        ),
        onBack = onBack,
    )
}
