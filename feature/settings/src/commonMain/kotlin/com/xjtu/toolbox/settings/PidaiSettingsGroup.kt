package com.xjtu.toolbox.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference

@Composable
internal fun PidaiSettingsGroup(store: SettingsStore, host: SettingsHost, overlay: SettingsOverlayHost) {
    val strings = SettingsStrings.current
    val enabled = store.agentEnabled
    val appearance = host.agentAppearanceSection
    val reminders = host.agentReminderSection
    val model = host.agentModelPage

    SettingsCard(Modifier.padding(top = 8.dp)) {
        SwitchPreference(
            title = strings.agentEnabledTitle,
            checked = enabled,
            summary = if (enabled) strings.agentEnabledSummary else strings.agentDisabledSummary,
            startAction = { SettingsIcon(Icons.Default.SmartToy, SettingsColors.Purple) },
            onCheckedChange = { store.agentEnabled = it },
        )
    }
    if (appearance == null && reminders == null && model == null) return

    SmallTitle(strings.agentPreferencesTitle)
    SettingsCard {
        if (appearance != null) {
            ArrowPreference(
                title = strings.agentAppearanceTitle,
                summary = strings.agentAppearanceSummary,
                startAction = { SettingsIcon(Icons.Default.Palette, SettingsColors.Pink) },
                enabled = enabled,
                onClick = {
                    overlay.open("agent-appearance") { back ->
                        SettingsSubPage(strings.agentAppearanceTitle, back) { appearance() }
                    }
                },
            )
        }
        if (reminders != null) {
            ArrowPreference(
                title = strings.agentRemindersTitle,
                summary = strings.agentRemindersSummary,
                startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Orange) },
                enabled = enabled,
                onClick = {
                    overlay.open("agent-reminders") { back ->
                        SettingsSubPage(strings.agentRemindersTitle, back) { reminders() }
                    }
                },
            )
        }
        if (model != null) {
            ArrowPreference(
                title = strings.agentModelTitle,
                summary = strings.agentModelSummary,
                startAction = { SettingsIcon(Icons.Default.AutoAwesome, SettingsColors.Blue) },
                enabled = enabled,
                onClick = {
                    overlay.open("agent-model") { back -> model(strings.agentModelTitle, back) }
                },
            )
        }
    }
}
