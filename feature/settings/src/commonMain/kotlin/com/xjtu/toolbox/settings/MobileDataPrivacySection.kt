package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.runtime.*
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference

@Composable
fun MobileDataPrivacySection(
    readExamPlace: () -> Boolean,
    writeExamPlace: (Boolean) -> Unit,
    cacheAndDiagnostics: @Composable () -> Unit = {},
    archive: @Composable () -> Unit = {},
) {
    var visible by remember { mutableStateOf(runCatching { readExamPlace() }.getOrNull()) }
    SmallTitle(SettingsStrings.current.groupDataPrivacy)
    SettingsCard {
        cacheAndDiagnostics()
        SwitchPreference(
            title = SettingsStrings.current.settingsWidgetSensitiveTitle,
            summary = if (visible == null) SettingsStrings.current.mobileDataPrivacySectionCannotReadSettingsTryAgain else SettingsStrings.current.settingsWidgetSensitiveDesc,
            checked = visible == true,
            startAction = { SettingsIcon(Icons.Default.EventSeat, SettingsColors.Teal) },
            onCheckedChange = {
                try {
                    if (visible != null) writeExamPlace(it)
                    visible = readExamPlace()
                } catch (_: Exception) {
                    visible = null
                    com.xjtu.toolbox.platform.showBriefMessage(SettingsStrings.current.mobileDataPrivacySectionCannotConfirmSettingsTryAgain)
                }
            },
        )
        archive()
    }
}
