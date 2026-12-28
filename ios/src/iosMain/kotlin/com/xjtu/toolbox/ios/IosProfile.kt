package com.xjtu.toolbox.ios

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.account.AccountManagerScreen
import com.xjtu.toolbox.account.AccountProfileContent
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.ProfileMenuGroup
import com.xjtu.toolbox.demo.accounts
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.overlay.RoundDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.xjtu.toolbox.main.PageFrame
import androidx.compose.ui.input.nestedscroll.nestedScroll

/** 退出、切换会把当前页面整个拆掉，作业不能挂在页面的作用域上，不然做到一半就被取消。 */
private val accountScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/** iOS 的「我的」：组件与桌面、手机上的是同一份。 */
@Composable
internal fun IosProfileScreen(context: IosPageContext, frame: PageFrame) {
    val workspace = context.workspace
    val demo = workspace.demo?.student
    val state by workspace.accounts.changes.collectAsState(workspace.accounts.current())
    var confirming by remember { mutableStateOf(false) }
    val accountId = demo?.studentId ?: workspace.accountId

    Box(Modifier.nestedScroll(frame.scrollBehavior.nestedScrollConnection)) { AccountProfileContent(
        name = demo?.name ?: workspace.nickname ?: accountId,
        accountId = accountId,
        subtitle = demo?.department ?: workspace.accountType.displayName,
        accountCount = state.accounts.size + if (demo != null) 1 else 0,
        bottomPadding = frame.bottomPadding,
        topPadding = frame.topPadding,
        onNavigate = context.open,
        sponsor = demo == null,
    ) {
        // 单独一张，不和日常入口挤在一组里
        ProfileMenuGroup {
            PreferenceItem(if (demo != null) "退出演示账号" else "退出当前账号", icon = { SettingsIcon(Icons.AutoMirrored.Filled.Logout, DzhzTheme.colors.danger) }, danger = true, onClick = { confirming = true })
        }
    } }

    if (confirming) {
        RoundDialog(
            show = true,
            title = if (demo != null) "退出演示账号？" else "退出当前账号？",
            summary = if (demo != null) "演示账号会保留，之后可在「账号管理」中切回。"
                else "账号仍保存在本机，可在「账号管理」中切回或删除。",
            onDismissRequest = { confirming = false },
        ) {
            DialogButtons(
                "退出",
                {
                    confirming = false
                    if (demo != null) leaveDemo(workspace) else logout(workspace)
                },
                cancel = "取消",
                onCancel = { confirming = false },
            )
        }
    }
}

private fun leaveDemo(workspace: IosWorkspace) {
    if (!workspace.options.leave()) showFailure("保存失败，请重试")
}

private fun logout(workspace: IosWorkspace) {
    accountScope.launch {
        try {
            workspace.accounts.logout()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            showFailure(FriendlyError.of(failure, "退出"))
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
