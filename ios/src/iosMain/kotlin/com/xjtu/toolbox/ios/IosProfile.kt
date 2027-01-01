package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.xjtu.toolbox.account.AccountManagerScreen
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.ProfileLogoutDialogState
import com.xjtu.toolbox.account.ProfileScreen
import com.xjtu.toolbox.demo.accounts
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.ios.l10n.IosStrings
import com.xjtu.toolbox.main.PageFrame
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.glass.rememberReportedScrollState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 退出、切换会把当前页面整个拆掉，作业不能挂在页面的作用域上，不然做到一半就被取消。 */
private val accountScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/** iOS 的「我的」：组件与桌面、手机上的是同一份。 */
@Composable
internal fun IosProfileScreen(context: IosPageContext, frame: PageFrame) {
    val workspace = context.workspace
    val demo = workspace.demo?.student
    val state by workspace.accounts.changes.collectAsState(workspace.accounts.current())
    val accountId = demo?.studentId ?: workspace.accountId
    val name = demo?.name ?: workspace.nickname ?: accountId
    val iosStrings = IosStrings.current

    ProfileScreen(
        isLoggedIn = accountId.isNotEmpty(),
        name = name,
        subtitle = listOfNotNull(
            accountId.takeIf { it != name },
            demo?.major?.takeIf { it.isNotBlank() } ?: demo?.department ?: workspace.accountType.displayName,
        ).joinToString("\n"),
        tags = if (demo != null) {
            listOfNotNull(
                demo.academy.takeIf { it.isNotBlank() },
                demo.className.takeIf { it.isNotBlank() },
            )
        } else emptyList(),
        onNavigate = context.open,
        accountCount = state.accounts.size + if (demo != null) 1 else 0,
        showStudentInfo = false,
        showDownloads = true,
        showPlugins = true,
        pluginsTitle = iosStrings.profilePluginsTitle,
        pluginsSubtitle = iosStrings.profilePluginsSummary,
        showTips = true,
        showFeedback = true,
        showCommunity = true,
        showSettings = true,
        showSponsor = demo == null,
        logoutLabel = if (demo != null) iosStrings.profileExitDemo else iosStrings.profileLogoutCurrent,
        logoutDialog = ProfileLogoutDialogState(
            title = if (demo != null) iosStrings.profileExitDemoTitle else iosStrings.profileLogoutCurrentTitle,
            summary = if (demo != null) iosStrings.profileExitDemoSummary else iosStrings.profileLogoutCurrentSummary,
            confirmLabel = iosStrings.commonActionLogout,
            cancelLabel = iosStrings.commonCancel,
            danger = true,
        ),
        onLogoutClick = {
            if (demo != null) leaveDemo(workspace) else logout(workspace)
        },
        scrollState = rememberReportedScrollState(frame.scrollBehavior),
        scrollConnection = frame.scrollBehavior.nestedScrollConnection,
        topPadding = frame.topPadding,
        bottomPadding = frame.bottomPadding,
        useReadableWidth = true,
    )
}

private fun leaveDemo(workspace: IosWorkspace) {
    if (!workspace.options.leave()) showFailure(IosStrings.current.commonSaveFailedRetry)
}

private fun logout(workspace: IosWorkspace) {
    accountScope.launch {
        try {
            workspace.accounts.logout()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            showFailure(FriendlyError.of(failure, IosStrings.current.profileActionLogout))
        }
    }
}

/** 账号管理：添加、切换、改密码、删除。演示账号也在这里切。 */
@Composable
internal fun IosAccountsPage(context: IosPageContext) {
    val workspace = context.workspace
    val demo = workspace.demo != null
    val state by workspace.accounts.changes.collectAsState(workspace.accounts.current())
    AccountManagerScreen(
        accountManager = remember(workspace) { workspace.options.accounts(workspace.accounts) },
        activeAccountId = if (demo) DEMO_ACCOUNT_ID else workspace.accountId,
        canAddAccount = !demo,
        canManageRealAccounts = !demo,
        accountsRevision = state to workspace.options.added,
        onOpenSettings = { context.open(AppRoute.Settings) },
        onBack = context.back,
    )
}
