package com.xjtu.toolbox.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.nav.AppRoute
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 没接入的功能一律落到这里：说清楚是「iOS 暂不支持」，而不是出错。 */
@Composable
internal fun IosUnsupportedScreen(route: AppRoute, onBackHome: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Box(
        modifier = Modifier.fillMaxSize().background(colors.surface).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "「${BottomBarTabs.label(route)}」iOS 暂不支持",
                color = colors.onSurface,
                style = MiuixTheme.textStyles.title3,
                textAlign = TextAlign.Center,
            )
            Text(
                "iOS 版正在逐步接入。",
                color = colors.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.body2,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onBackHome, colors = ButtonDefaults.buttonColorsPrimary()) {
                Text("回到首页", color = colors.onPrimary)
            }
        }
    }
}
