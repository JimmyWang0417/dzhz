package com.xjtu.toolbox.desktop

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.account.AccountProfileContent
import com.xjtu.toolbox.account.ProfileMenuGroup
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.overlay.RoundDialog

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
    var confirmingLogout by remember { mutableStateOf(false) }

    AccountProfileContent(
        name = name,
        accountId = accountId,
        subtitle = demo?.department ?: account?.accountType?.displayName,
        accountCount = accountCount,
        bottomPadding = bottomPadding,
        onNavigate = onNavigate,
        sponsor = demo == null,
    ) {
        ProfileMenuGroup {
            PreferenceItem(
                title = strings.routePlugins,
                summary = strings.profilePluginsSummary,
                icon = { SettingsIcon(Icons.Outlined.Extension, DzhzTheme.colors.accent) },
                showChevron = true,
                onClick = { onNavigate(AppRoute.Plugins) },
            )
        }
        // 退出登录单独一张：危险操作不和日常入口挤在一组里
        ProfileMenuGroup {
            PreferenceItem(strings.profileLogoutItem, icon = { SettingsIcon(Icons.AutoMirrored.Filled.Logout, DzhzTheme.colors.danger) }, danger = true, onClick = { confirmingLogout = true })
        }
    }

    if (confirmingLogout) {
        RoundDialog(
            show = true,
            title = strings.profileLogoutTitle,
            summary = if (demo != null) strings.profileLogoutDemoSummary
                else strings.profileLogoutSummary,
            onDismissRequest = { confirmingLogout = false },
        ) {
            DialogButtons(
                strings.profileLogoutConfirm,
                {
                    confirmingLogout = false
                    onLogout()
                },
                cancel = common.cancel,
                onCancel = { confirmingLogout = false },
            )
        }
    }
}
