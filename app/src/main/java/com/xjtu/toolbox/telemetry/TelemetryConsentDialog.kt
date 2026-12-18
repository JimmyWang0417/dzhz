package com.xjtu.toolbox.telemetry

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 用户协议之后的单向自愿选择。点外面或返回键等同「暂不开启」，不会隐式同意；
 * 以后可在「设置 → 数据与隐私 → 匿名使用统计」重新开启。
 */
@Composable
internal fun TelemetryConsentDialog(onAllow: () -> Unit, onDecline: () -> Unit) {
    WindowDialog(
        show = true,
        title = "匿名使用统计",
        summary = "是否允许岱宗盒子收集匿名使用统计，帮助我们了解活跃设备和版本使用情况？",
        onDismissRequest = onDecline,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = "仅在你允许后上报：随机生成的安装标识、应用版本、平台，以及每个自然日的一次活跃记录。" +
                    "不会收集学号、账号、成绩、课表、聊天或公告正文，也不使用广告或设备硬件标识。" +
                    "可随时在「设置 → 数据与隐私」关闭，关闭后停止上报并删除服务端对应记录。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(14.dp))
            TextButton(
                text = "允许匿名统计",
                onClick = onAllow,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            Spacer(Modifier.height(8.dp))
            TextButton(
                text = "暂不开启",
                onClick = onDecline,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
