package com.xjtu.toolbox.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.account.ProfileLogoutDialogState
import com.xjtu.toolbox.account.ProfileScreen
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.l10n.CommonStrings

/** 桌面端的「我的」：当前账号、账号管理、常用入口、设置与退出。组件与手机上的「我的」是同一份。 */
@Composable
internal fun DesktopProfileScreen(
    auth: DesktopAuth,
    demo: com.xjtu.toolbox.demo.DemoStudent? = null,
    bottomPadding: Dp,
    onNavigate: (AppRoute) -> Unit,
    onLogout: () -> Unit,
) {
    val accountId = demo?.studentId ?: auth.activeAccountId.orEmpty()
    val account = remember(accountId) { if (demo == null) auth.accountStore.get(accountId) else null }
    val accountCount = remember(accountId, demo) { auth.accountStore.list().size + if (demo != null) 1 else 0 }
    val name = demo?.name ?: account?.nickname?.takeIf { it.isNotBlank() } ?: accountId
    val strings = DesktopStrings.current
    val common = CommonStrings.current

    ProfileScreen(
        isLoggedIn = accountId.isNotEmpty(),
        name = name,
        subtitle = listOfNotNull(
            accountId.takeIf { it != name },
            demo?.major?.takeIf { it.isNotBlank() } ?: demo?.department ?: account?.accountType?.displayName,
        ).joinToString("\n"),
        tags = if (demo != null) {
            listOfNotNull(
                demo.academy.takeIf { it.isNotBlank() },
                demo.className.takeIf { it.isNotBlank() },
            )
        } else emptyList(),
        onNavigate = onNavigate,
        accountCount = accountCount,
        showStudentInfo = false,
        showDownloads = true,
        showPlugins = true,
        pluginsTitle = strings.routePlugins,
        pluginsSubtitle = strings.profilePluginsSummary,
        showTips = true,
        showFeedback = true,
        showCommunity = true,
        showSettings = true,
        showSponsor = demo == null,
        logoutLabel = strings.profileLogoutItem,
        logoutDialog = ProfileLogoutDialogState(
            title = strings.profileLogoutTitle,
            summary = if (demo != null) strings.profileLogoutDemoSummary else strings.profileLogoutSummary,
            confirmLabel = strings.profileLogoutConfirm,
            cancelLabel = common.cancel,
            danger = true,
        ),
        onLogoutClick = onLogout,
        bottomPadding = bottomPadding,
        useReadableWidth = true,
    )
}
