package com.xjtu.toolbox.mobile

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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.PidaiAppearancePanel
import com.xjtu.toolbox.agent.PidaiBriefRules
import com.xjtu.toolbox.agent.ProactiveLevel
import com.xjtu.toolbox.agent.ProactiveLevelPicker
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.agent.WeeklyReportPreferences
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.data.l10n.DataStrings
import io.github.dzhz.ui.controls.Switch
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.launch

/**
 * HarmonyOS / Ktor 小岱设置面板：形象、主动提醒档位（关/少/标准）、小岱周报开关与每日预算说明。
 */
@Composable
internal fun KtorPidaiPushSection(workspace: KtorWorkspace, persona: Boolean = true) {
    val coreStrings = CoreStrings.current
    val dataStrings = DataStrings.current
    val scope = rememberCoroutineScope()
    val accountId = workspace.accountId
    var weeklyOn by remember(accountId) { mutableStateOf(WeeklyReportPreferences.isEnabled(accountId)) }

    fun syncSchedule() {
        scope.launch {
            workspace.platform.notifications.syncPidaiDeferredSchedule(accountId, workspace::isCurrent)
        }
    }

    PidaiAppearancePanel(persona = persona) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProactiveLevelPicker(
                summary = {
                    when (it) {
                        ProactiveLevel.OFF -> coreStrings.proactiveOffSummary
                        ProactiveLevel.LOW -> coreStrings.proactiveLowSummary
                        ProactiveLevel.STANDARD -> coreStrings.proactiveStandardSummary
                    }
                },
                onPicked = ::syncSchedule,
            )
            val proactiveEnabled = ProactiveRules.proactiveLevel != ProactiveLevel.OFF
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (proactiveEnabled) 1f else 0.45f)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(dataStrings.pidaiWeeklyReportToggle, style = DzhzTheme.type.small)
                    Text(
                        dataStrings.pidaiWeeklyReportDesc,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = weeklyOn,
                    enabled = proactiveEnabled,
                    onCheckedChange = { enabled ->
                        weeklyOn = enabled
                        WeeklyReportPreferences.setEnabled(enabled, accountId)
                        syncSchedule()
                    },
                )
            }
            Text(
                dataStrings.pidaiProactiveBudgetNote(PidaiBriefRules.DAILY_BUDGET),
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
            )
        }
    }
}
