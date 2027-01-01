package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.platform.PermissionResult
import com.xjtu.toolbox.platform.SystemPermission
import com.xjtu.toolbox.platform.rememberPermissionGate
import com.xjtu.toolbox.platform.rememberPickTextFile
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.theme.DzhzTheme

/** 把系统日历显示进日程，要各端给的：授权、开关存在哪、有哪些日历。 */
interface SystemCalendarAccess {
    val permission: SystemPermission
    val preferences: SystemCalendarPreferences

    /** 设备上的全部日历；没授权或读失败返回空表。 */
    suspend fun sources(): List<SystemCalendarSource>
}

/**
 * 「在日程里显示系统日历」及细项，设置页和日程页的日历面板共用。
 * 默认关，打开时才申请权限，拒绝了就不打开。权限之后被收回时开关显示为关，再点一次重新申请；
 * 系统不再弹窗的，下面多一行去系统设置。
 */
@Composable
fun SystemCalendarSection(access: SystemCalendarAccess, enabled: Boolean = true) {
    val strings = ScheduleStrings.current
    val tint = DzhzTheme.colors.accent
    val preferences = access.preferences
    val gate = rememberPermissionGate(access.permission)
    val granted = gate.result == PermissionResult.Granted
    var on by remember(access) { mutableStateOf(preferences.enabled) }
    var widget by remember(access) { mutableStateOf(preferences.showInWidget) }
    var agent by remember(access) { mutableStateOf(preferences.shareWithAgent) }
    var hidden by remember(access) { mutableStateOf(preferences.hiddenCalendars) }
    var calendars by remember(access) { mutableStateOf<List<SystemCalendarSource>>(emptyList()) }
    val shown = enabled && on && granted

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { on = preferences.enabled }
    LaunchedEffect(access, shown) { calendars = if (shown) access.sources() else emptyList() }

    fun commit(value: Boolean) {
        on = value
        preferences.enabled = value
    }

    SmallTitle(strings.calPanelTitle)
    SettingsCard {
        SwitchPreference(
            title = strings.calShowTitle,
            summary = if (on && !granted) strings.calShowRevoked else strings.calShowSummary,
            checked = on && granted,
            enabled = enabled,
            startAction = { SettingsIcon(Icons.Default.Event, tint) },
            onCheckedChange = { value ->
                if (!value || granted) commit(value)
                else gate.ask { if (it == PermissionResult.Granted) commit(true) else showFailure(strings.calShowNoPermission) }
            },
        )
        if (enabled && gate.result == PermissionResult.Blocked) {
            ArrowPreference(
                title = CommonStrings.current.openSettings,
                summary = strings.calShowAllowInSettings,
                startAction = { SettingsIcon(Icons.Default.Settings, tint) },
                onClick = access.permission::openSettings,
            )
        }
        if (shown) {
            SwitchPreference(
                title = strings.calShowWidgetTitle,
                summary = strings.calShowWidgetSummary,
                checked = widget,
                startAction = { SettingsIcon(Icons.Default.Widgets, tint) },
                onCheckedChange = {
                    widget = it
                    preferences.showInWidget = it
                },
            )
            SwitchPreference(
                title = strings.calShowAgentTitle,
                summary = strings.calShowAgentSummary,
                checked = agent,
                startAction = { SettingsIcon(Icons.Default.SmartToy, tint) },
                onCheckedChange = {
                    agent = it
                    preferences.shareWithAgent = it
                },
            )
        }
    }
    if (calendars.size > 1) {
        SmallTitle(strings.calShowPick)
        SettingsCard {
            calendars.forEach { calendar ->
                SwitchPreference(
                    title = calendar.name,
                    summary = calendar.account.ifBlank { null },
                    checked = calendar.id !in hidden,
                    onCheckedChange = { value ->
                        hidden = if (value) hidden - calendar.id else hidden + calendar.id
                        preferences.hiddenCalendars = hidden
                    },
                )
            }
        }
    }
}

/** 日程页「系统日历」面板下半部分：把系统日历显示进来，以及日历文件的导入导出。[onIcs] 收选中的 ICS 正文。 */
@Composable
fun SystemCalendarExtras(access: SystemCalendarAccess, onIcs: (String) -> Unit, onExport: (() -> Unit)?, onDismiss: () -> Unit) {
    val strings = ScheduleStrings.current
    val pickIcs = rememberPickTextFile(
        onLoaded = { text ->
            onDismiss()
            onIcs(text)
        },
        onError = ::showFailure,
    )
    Column(Modifier.fillMaxWidth()) {
        SystemCalendarSection(access)
        SmallTitle(strings.calSectionIo)
        SettingsCard {
            ArrowPreference(
                title = strings.calImportIcsTitle,
                summary = strings.calImportIcsSummary,
                startAction = { SettingsIcon(Icons.Default.Upload, DzhzTheme.colors.accent) },
                onClick = pickIcs,
            )
            onExport?.let { ExportIcsPreference(it) }
        }
    }
}
