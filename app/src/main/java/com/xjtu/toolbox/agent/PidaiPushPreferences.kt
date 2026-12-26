package com.xjtu.toolbox.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.report.WeeklyReport
import com.xjtu.toolbox.settings.SettingsSubPage
import com.xjtu.toolbox.ui.components.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun PidaiPushPreferences() {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ProactiveLevelPicker(
                summary = {
                    when (it) {
                        ProactiveLevel.OFF -> "关闭点击回复、主动提醒、简报与定时任务"
                        ProactiveLevel.LOW -> "只提醒考试、上课、余额这类正事，不闲聊；每天早上一份简报"
                        ProactiveLevel.STANDARD -> "偶尔也会闲聊几句；早上简报、晚上明日预告"
                    }
                },
                // 后台简报跟着这一档开关
                onPicked = { PidaiJobScheduler.apply(context) },
            )
            WeeklyReportRow(enabled = ProactiveRules.proactiveLevel != ProactiveLevel.OFF)
            Text(
                "后台任务使用你的 API Key，每天最多 ${PidaiJobWorker.DAILY_BUDGET} 次，仅使用已同步的数据。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            StudySettingsEntry(StudyReminderService.running) { close ->
                SettingsSubPage(title = "小岱督学", onBack = close) {
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        StudyPreferences()
                    }
                }
            }
    }
}

/** 周报开关：跟着「主动提醒」走，关掉主动提醒时一并不发。 */
@Composable
private fun WeeklyReportRow(enabled: Boolean) {
    val context = LocalContext.current
    var on by rememberSaveable { mutableStateOf(WeeklyReport.isEnabled(context)) }
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("每周日晚发周报", style = MiuixTheme.textStyles.body2)
            Text(
                "本周作业、下周 DDL、校园卡消费，外加小岱一句点评；进消息收纳并发通知",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = on,
            enabled = enabled,
            onCheckedChange = {
                on = it
                WeeklyReport.setEnabled(context, it)
            },
        )
    }
}
