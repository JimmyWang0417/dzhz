package com.xjtu.toolbox.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.AccountProfileContent
import com.xjtu.toolbox.account.ProfileMenuGroup
import com.xjtu.toolbox.account.profilePressOverlay
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.CouiPreferenceSpec
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
    ) {
        // 退出登录单独一张：危险操作不和日常入口挤在一组里
        ProfileMenuGroup {
            Box(
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = CouiPreferenceSpec.rowMinHeight)
                    .profilePressOverlay { confirmingLogout = true },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.AutoMirrored.Filled.Logout, null,
                        Modifier.size(CouiPreferenceSpec.iconSize),
                        tint = MiuixTheme.colorScheme.error,
                    )
                    Spacer(Modifier.width(CouiPreferenceSpec.iconSpacing))
                    Text(
                        "退出当前账号",
                        fontSize = CouiPreferenceSpec.titleSize,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    if (confirmingLogout) {
        OverlayDialog(
            show = true,
            title = "退出当前账号？",
            summary = if (demo != null) "演示账号会保留，之后可在「账号管理」中切回。"
                else "本机保存的密码和登录状态会被删除；还有其他账号时会自动切换过去。",
            onDismissRequest = { confirmingLogout = false },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = { confirmingLogout = false }, modifier = Modifier.weight(1f))
                TextButton(
                    text = "退出",
                    onClick = {
                        confirmingLogout = false
                        onLogout()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
