package com.xjtu.toolbox.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Browser-backed accounts use the same profile controls without collecting passwords in the app. */
@Composable
fun BrowserSessionContent(
    active: Boolean,
    hasSession: Boolean,
    busy: Boolean,
    label: String,
    padding: PaddingValues,
    login: () -> Unit,
    logout: () -> Unit,
    onBack: () -> Unit,
    website: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        com.xjtu.toolbox.ui.glass.CouiToolbarActionButton(onBack) {
            top.yukonga.miuix.kmp.basic.Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
        }
        ProfileHeroCard(
            isLoggedIn = active,
            name = if (active) "$label 已登录" else "登录$label",
            subtitle = if (busy) "正在验证会话…" else "在学校页面完成统一身份认证与二次验证",
            tags = emptyList(),
            avatar = null,
            avatarVersion = 0,
            onClick = { if (!busy) { if (active) onBack() else login() } },
        )
        ProfileMenuGroup {
            if (!active) ProfileMenuRow(Icons.AutoMirrored.Filled.OpenInNew, colors.primary,
                "登录$label", { if (!busy) login() }, "密码仅提交给学校，退出应用后需重新认证")
            ProfileMenuRow(Icons.AutoMirrored.Filled.OpenInNew, colors.primary,
                "打开学校网站", website, "在校方页面查看完整服务")
            if (hasSession) ProfileMenuRow(Icons.AutoMirrored.Filled.ExitToApp, colors.error,
                "退出并清除会话", { if (!busy) logout() }, "切换账号前先退出当前会话")
        }
    }
}
