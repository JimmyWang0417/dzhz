package com.xjtu.toolbox.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.report.WeeklyReport
import com.xjtu.toolbox.settings.SettingsSubPage
import io.github.dzhz.ui.controls.Switch
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.PreferenceSpec
import io.github.dzhz.ui.theme.DzhzTheme

@Composable
fun PidaiPushPreferences() {
    val context = LocalContext.current
    val strings = AppStrings.current
    val inset = Modifier.padding(horizontal = PreferenceSpec.rowPaddingHorizontal)
    Column(Modifier.padding(top = PreferenceSpec.rowPaddingVertical)) {
        ProactiveLevelPicker(
            summary = {
                when (it) {
                    ProactiveLevel.OFF -> strings.agentProactiveOff
                    ProactiveLevel.LOW -> strings.agentProactiveLow
                    ProactiveLevel.STANDARD -> strings.agentProactiveStandard
                }
            },
            onPicked = { PidaiJobScheduler.apply(context) },
            modifier = inset,
        )
        WeeklyReportRow(enabled = ProactiveRules.proactiveLevel != ProactiveLevel.OFF)
        Text(
            strings.agentProactiveBudgetNote(PidaiJobWorker.DAILY_BUDGET),
            modifier = inset.padding(vertical = 8.dp),
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        StudySettingsEntry(StudyReminderService.running) { close ->
            SettingsSubPage(title = strings.agentStudyTitle, onBack = close) {
                Column(
                    Modifier.padding(
                        horizontal = PreferenceSpec.cardHorizontalMargin,
                        vertical = 8.dp,
                    ),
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
        Modifier.fillMaxWidth().padding(
            horizontal = PreferenceSpec.rowPaddingHorizontal,
            vertical = PreferenceSpec.rowPaddingVertical,
        ),
        horizontalArrangement = Arrangement.spacedBy(PreferenceSpec.iconSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(PreferenceSpec.summarySpacing)) {
            Text(
                AppStrings.current.agentWeeklyReportToggle,
                style = DzhzTheme.type.body,
                fontWeight = FontWeight.Medium,
                color = if (enabled) DzhzTheme.colors.ink else DzhzTheme.colors.muted.copy(alpha = 0.5f),
            )
            Text(
                AppStrings.current.agentWeeklyReportDesc,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
        }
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
