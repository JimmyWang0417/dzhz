package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.demo.DemoAccountSettings
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.settings.SettingsScreen
import com.xjtu.toolbox.ui.components.TextLink
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 没进演示账号时的样子。直连学校的登录做好以后，登录页放在这里。 */
@Composable
internal fun IosGuestContent(options: DemoAccountSettings, onAppearanceChanged: () -> Unit) {
    var settingsOpen by remember { mutableStateOf(false) }
    if (settingsOpen) {
        SettingsScreen(
            store = iosSettings,
            host = remember { IosSettingsHost(notifyAppearanceChanged = onAppearanceChanged) },
            onBack = { settingsOpen = false },
        )
        return
    }
    val colors = MiuixTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("岱宗盒子", color = colors.onSurface, style = MiuixTheme.textStyles.title1)
        Text(
            "iOS 版还不能登录学校账号，可以先用演示账号看看。里面的课表、成绩都是示例。",
            color = colors.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.body2,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        Button(
            onClick = { if (!options.add() || !options.select()) showBriefMessage("保存失败，请重试") },
            colors = ButtonDefaults.buttonColorsPrimary(),
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
        ) { Text("进入演示账号", color = colors.onPrimary) }
        TextLink(text = "设置", onClick = { settingsOpen = true })
    }
}
