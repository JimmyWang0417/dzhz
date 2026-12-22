package com.xjtu.toolbox.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.report.WeeklyReport
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.SinkFeedback

@Composable
fun PidaiAppearancePanel(modifier: Modifier = Modifier) {
    MobilePidaiAppearancePanel(modifier) { PidaiPushPreferences() }
}

@Composable
fun PidaiPushPreferences() {
    val context = LocalContext.current
    val proactiveLevel = ProactiveRules.proactiveLevel
    LaunchedEffect(Unit) { ProactiveRules.loadProactiveLevel(context) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "主动提醒",
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(top = 4.dp),
            )
            // 三选一，不给用户填分钟数——普通人不会去算冷却时长该设多少。
            ProactiveLevelRow(
                title = "关",
                summary = "关闭点击回复、主动提醒、简报与定时任务",
                selected = proactiveLevel == ProactiveLevel.OFF,
                onClick = { ProactiveRules.setProactiveLevel(context, ProactiveLevel.OFF) },
            )
            ProactiveLevelRow(
                title = "少",
                summary = "只提醒考试、上课、余额这类正事，不闲聊；每天早上一份简报",
                selected = proactiveLevel == ProactiveLevel.LOW,
                onClick = { ProactiveRules.setProactiveLevel(context, ProactiveLevel.LOW) },
            )
            ProactiveLevelRow(
                title = "标准",
                summary = "偶尔也会闲聊几句；早上简报、晚上明日预告",
                selected = proactiveLevel == ProactiveLevel.STANDARD,
                onClick = { ProactiveRules.setProactiveLevel(context, ProactiveLevel.STANDARD) },
            )
            WeeklyReportRow(enabled = proactiveLevel != ProactiveLevel.OFF)
            Text(
                "后台任务使用你的 API Key，每天最多 ${PidaiJobWorker.DAILY_BUDGET} 次，仅使用已同步的数据。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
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

/** 「主动提醒」三选一里的一行：单选样式，选中态是一个实心圆点。 */
@Composable
private fun ProactiveLevelRow(
    title: String,
    summary: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = SinkFeedback(),
                onClick = onClick,
            )
            .semantics { this.selected = selected; contentDescription = "主动提醒：$title" }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ringColor = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.outline
        Box(
            Modifier
                .size(18.dp)
                .squircleBorder(width = { 1.5.dp }, color = { ringColor }, cornerRadius = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.primary)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.body2, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            Text(summary, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}
