package com.xjtu.toolbox.agent

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.report.WeeklyReport
import io.github.dzhz.ui.controls.Switch
import com.xjtu.toolbox.settings.SettingsSubPage
import com.xjtu.toolbox.app.l10n.AppStrings

/** @param inset 放进设置卡片时左右让出的边距；「小岱督学」那一行自己带边距，不重复加 */
@Composable
fun PidaiPushPreferences(inset: Dp = 0.dp) {
    val context = LocalContext.current
    val sides = Modifier.padding(horizontal = inset)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ProactiveLevelPicker(
                summary = {
                    when (it) {
                        ProactiveLevel.OFF -> AppStrings.current.agentProactiveOff
                        ProactiveLevel.LOW -> AppStrings.current.agentProactiveLow
                        ProactiveLevel.STANDARD -> AppStrings.current.agentProactiveStandard
                    }
                },
                // 后台简报跟着这一档开关
                onPicked = { PidaiJobScheduler.apply(context) },
                modifier = sides,
            )
            WeeklyReportRow(enabled = ProactiveRules.proactiveLevel != ProactiveLevel.OFF, sides)
            Text(
                AppStrings.current.agentProactiveBudgetNote(PidaiJobWorker.DAILY_BUDGET),
                modifier = sides,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
            StudySettingsEntry(StudyReminderService.running) { close ->
                SettingsSubPage(title = AppStrings.current.agentStudyTitle, onBack = close) {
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
private fun WeeklyReportRow(enabled: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var on by rememberSaveable { mutableStateOf(WeeklyReport.isEnabled(context)) }
    Row(
        modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(AppStrings.current.agentWeeklyReportToggle, style = DzhzTheme.type.small)
            Text(
                AppStrings.current.agentWeeklyReportDesc,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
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
