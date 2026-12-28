package com.xjtu.toolbox.desktop

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.lists.PreferenceItem
import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.account.AccountProfileContent
import com.xjtu.toolbox.account.ProfileMenuGroup
import com.xjtu.toolbox.nav.AppRoute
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
        // 退出登录单独一张：危险操作不和日常入口挤在一组里
        ProfileMenuGroup {
            PreferenceItem("退出当前账号", icon = { SettingsIcon(Icons.AutoMirrored.Filled.Logout, DzhzTheme.colors.danger) }, danger = true, onClick = { confirmingLogout = true })
        }
    }

    if (confirmingLogout) {
        RoundDialog(
            show = true,
            title = "退出当前账号？",
            summary = if (demo != null) "演示账号会保留，之后可在「账号管理」中切回。"
                else "本机保存的密码和登录状态会被删除；还有其他账号时会自动切换过去。",
            onDismissRequest = { confirmingLogout = false },
        ) {
            DialogButtons(
                "退出",
                {
                    confirmingLogout = false
                    onLogout()
                },
                cancel = "取消",
                onCancel = { confirmingLogout = false },
            )
        }
    }
}
