package com.xjtu.toolbox.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.BackButton
import com.xjtu.toolbox.ui.components.MorphingLoader
import com.xjtu.toolbox.ui.components.pageBackgroundColor
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

const val LOGIN_REQUIRED_MESSAGE = "请先在「我的」里登录校园账号"

/** A service requests authentication inside its own route, without replacing account management. */
@Composable
fun SiteLoginGate(
    title: String,
    service: String,
    failure: String?,
    onBack: (() -> Unit)?,
    onRetry: (() -> Unit)?,
    buttonLabel: String = "重试",
    asCard: Boolean = false,
    waiting: Boolean = false,
    lockedFor: Long = 0,
) {
    val frame = if (asCard) {
        Modifier.padding(horizontal = 28.dp).fillMaxWidth().height(280.dp).clip(RoundedCornerShape(28.dp)).background(AppCardColor)
    } else {
        Modifier.fillMaxSize().background(pageBackgroundColor).windowInsetsPadding(WindowInsets.statusBars)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Box(frame) {
        if (onBack != null) Box(Modifier.padding(start = 12.dp, top = 8.dp)) { BackButton(onBack) }
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold, color = MiuixTheme.colorScheme.onSurface)
            val message = failure
            if (message == null) {
                MorphingLoader(size = 40.dp)
                Text("正在连接${service}…", color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            } else {
                Text(message, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.Center)
                if (onRetry != null) {
                    // 一次只登一遍：这次结果出来之前、网关冷却没过之前都不能再点
                    val enabled = !waiting && lockedFor == 0L
                    Button(onClick = onRetry, enabled = enabled, colors = ButtonDefaults.buttonColorsPrimary()) {
                        Text(
                            if (lockedFor > 0L) "$lockedFor 秒后可重试" else buttonLabel,
                            color = if (enabled) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
      }
    }
}
