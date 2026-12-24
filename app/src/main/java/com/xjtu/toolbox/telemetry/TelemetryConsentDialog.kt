package com.xjtu.toolbox.telemetry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 用户协议之后的匿名统计选择：
 * - 「允许匿名使用统计」复选框默认勾选；用户可取消勾选后继续，也可直接点「暂不开启」；
 * - 点外面/返回键不隐式允许，按「暂不开启」处理；
 * - 两种选择都会生成并保存随机安装标识，用于分别统计正常活跃设备与暂不开启人数；
 * - 只有允许后才计入活跃/版本统计，之后可在设置里随时切换，沿用同一标识迁移。
 */
@Composable
internal fun TelemetryConsentDialog(onAllow: () -> Unit, onDecline: () -> Unit) {
    var allow by remember { mutableStateOf(true) }
    WindowDialog(
        show = true,
        title = "匿名使用统计",
        summary = "帮助我们了解活跃设备和版本使用情况。是否允许岱宗盒子收集匿名使用统计？",
        onDismissRequest = onDecline,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "允许后仅上报：随机安装标识、应用版本、平台，以及每个自然日的一次活跃记录。" +
                    "不会收集学号、账号、成绩、课表、聊天或公告正文，也不使用广告或设备硬件标识。",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Checkbox(
                    state = if (allow) ToggleableState.On else ToggleableState.Off,
                    onClick = { allow = !allow },
                )
                Text(
                    text = "允许匿名使用统计（默认勾选）",
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = "暂不开启也会生成并上报一个随机安装标识及「暂不开启」状态，仅用于统计选择人数，不会上报活跃或版本数据。" +
                    "之后在设置中重新开启，会沿用同一标识并转入正常统计。可随时在「设置 → 数据与隐私 → 匿名使用统计」切换。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(4.dp))
            TextButton(
                text = if (allow) "允许并继续" else "暂不开启并继续",
                onClick = { if (allow) onAllow() else onDecline() },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            if (allow) {
                Spacer(Modifier.height(2.dp))
                TextButton(
                    text = "暂不开启",
                    onClick = onDecline,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
