package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference

data class LibraryCountdownPreference(
    val title: String,
    val summary: String,
    val checked: Boolean,
    val available: Boolean = true,
    val onCheckedChange: (Boolean) -> Unit,
)

data class BulletinQuietPreference(
    val checked: Boolean,
    val available: Boolean,
    val onCheckedChange: (Boolean) -> Unit,
    val openSceneSettings: (() -> Unit)? = null,
)

enum class ScheduleTiming(private val description: () -> String) {
    EXACT({ SettingsStrings.current.settingsDynExactOn }),
    APPROXIMATE({ SettingsStrings.current.settingsDynExactOff }),
    FOREGROUND({ SettingsStrings.current.dynamicSchedulePreferenceContentUpdatesClassTimesForegroundSystem }),
    PROXY({ SettingsStrings.current.dynamicSchedulePreferenceContentLiveUpdatesForegroundBackgroundSystem });

    val summary: String get() = description()
}

@Composable
fun DynamicSchedulePreferenceContent(
    controls: DynamicScheduleControls,
    canPost: Boolean,
    requestPermission: ((Boolean?) -> Unit) -> Unit,
    openNotificationSettings: () -> Unit,
    timing: ScheduleTiming,
    openTimingSettings: (() -> Unit)? = null,
    grantedSettingsSummary: String = SettingsStrings.current.settingsDynSysOn,
    available: Boolean = true,
    bulletinQuiet: BulletinQuietPreference? = null,
    libraryCountdown: LibraryCountdownPreference? = null,
) {
    val enabled = controls.enabled
    SmallTitle(SettingsStrings.current.settingsDynGroup)
    SettingsCard {
        SwitchPreference(
            title = SettingsStrings.current.settingsDynScheduleTitle,
            summary = if (available) SettingsStrings.current.settingsDynScheduleDesc else SettingsStrings.current.dynamicSchedulePreferenceContentUnavailableBecauseSystemCannotHide,
            checked = enabled,
            startAction = { SettingsIcon(Icons.Default.EventNote, SettingsColors.Blue) },
            onCheckedChange = { controls.changeEnabled(it, canPost, requestPermission) },
            enabled = available || enabled,
        )
        libraryCountdown?.let { lib ->
            SwitchPreference(
                title = lib.title,
                summary = lib.summary,
                checked = lib.checked,
                startAction = { SettingsIcon(Icons.Default.EventSeat, SettingsColors.Orange) },
                onCheckedChange = lib.onCheckedChange,
                enabled = lib.available || lib.checked,
            )
        }
        if (enabled && available) {
            SwitchPreference(
                title = SettingsStrings.current.settingsDynWalkTitle,
                summary = SettingsStrings.current.settingsDynWalkDesc,
                checked = controls.walkHint,
                startAction = { SettingsIcon(Icons.Default.EventNote, SettingsColors.Green) },
                onCheckedChange = controls::changeWalkHint,
            )
            ArrowPreference(
                title = SettingsStrings.current.settingsDynExactTitle,
                summary = timing.summary,
                startAction = { SettingsIcon(Icons.Default.Alarm, SettingsColors.Orange) },
                onClick = openTimingSettings ?: {},
                enabled = openTimingSettings != null,
            )
            ArrowPreference(
                title = SettingsStrings.current.settingsDynSysTitle,
                summary = if (canPost) grantedSettingsSummary else SettingsStrings.current.settingsDynSysOff,
                startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Teal) },
                onClick = openNotificationSettings,
            )
        }
    }
    if (bulletinQuiet != null) {
        SmallTitle(SettingsStrings.current.dynamicSchedulePreferenceContentMuteApp)
        SettingsCard {
            SwitchPreference(
                title = SettingsStrings.current.dynamicSchedulePreferenceContentMuteDuringClassesLibraryVisits,
                summary = if (bulletinQuiet.available) {
                    SettingsStrings.current.dynamicSchedulePreferenceContentSilenceRoutineAcademicAlertsWhile
                } else {
                    SettingsStrings.current.dynamicSchedulePreferenceContentSystemCannotMuteIndividualAcademic
                },
                checked = bulletinQuiet.checked,
                startAction = { SettingsIcon(Icons.Default.NotificationsOff, SettingsColors.Pink) },
                onCheckedChange = bulletinQuiet.onCheckedChange,
                enabled = bulletinQuiet.available || bulletinQuiet.checked,
            )
            bulletinQuiet.openSceneSettings?.let { openScene ->
                ArrowPreference(
                    title = SettingsStrings.current.dynamicSchedulePreferenceContentSystemFocusModeDoNot,
                    summary = SettingsStrings.current.dynamicSchedulePreferenceContentSyncTimetableSystemCalendarSettings,
                    startAction = { SettingsIcon(Icons.Default.Tune, SettingsColors.Indigo) },
                    onClick = openScene,
                )
            }
        }
    }
}
