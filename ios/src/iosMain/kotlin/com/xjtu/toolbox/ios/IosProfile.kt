package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.AccountProfileContent
import com.xjtu.toolbox.account.ProfileMenuGroup
import com.xjtu.toolbox.account.profilePressOverlay
import com.xjtu.toolbox.demo.DemoStudent
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.CouiPreferenceSpec
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** iOS 的「我的」：组件与桌面、手机上的「我的」是同一份。 */
@Composable
internal fun IosProfileScreen(
    student: DemoStudent,
    bottomPadding: Dp,
    onNavigate: (AppRoute) -> Unit,
    onLeaveDemo: () -> Unit,
) {
    AccountProfileContent(
        name = student.name,
        accountId = student.studentId,
        subtitle = student.department,
        accountCount = 1,
        bottomPadding = bottomPadding,
        onNavigate = onNavigate,
    ) {
        // 单独一张，不和日常入口挤在一组里
        ProfileMenuGroup {
            Box(
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = CouiPreferenceSpec.rowMinHeight)
                    .profilePressOverlay(onClick = onLeaveDemo),
                contentAlignment = Alignment.Center,
            ) {
                val tint = MiuixTheme.colorScheme.error
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.AutoMirrored.Filled.Logout, null,
                        Modifier.size(CouiPreferenceSpec.iconSize),
                        tint = tint,
                    )
                    Spacer(Modifier.width(CouiPreferenceSpec.iconSpacing))
                    Text(
                        "退出演示账号",
                        fontSize = CouiPreferenceSpec.titleSize,
                        fontWeight = FontWeight.Medium,
                        color = tint,
                    )
                }
            }
        }
    }
}
