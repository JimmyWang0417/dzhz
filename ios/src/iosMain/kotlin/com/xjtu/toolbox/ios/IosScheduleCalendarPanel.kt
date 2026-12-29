package com.xjtu.toolbox.ios

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.platform.rememberPickTextFile
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.schedule.ExportIcsPreference
import com.xjtu.toolbox.schedule.SystemCalendarSource
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import kotlinx.coroutines.launch
import platform.UIKit.UIApplicationOpenSettingsURLString
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 日程页「系统日历与导入导出」里 iOS 自己的部分：把系统日历显示进来，以及日历文件的导入导出。 */
@Composable
internal fun IosScheduleCalendarPanel(onIcs: (String) -> Unit, onExport: (() -> Unit)?, onDismiss: () -> Unit) {
    val pickIcs = rememberPickTextFile(
        onLoaded = { text ->
            onDismiss()
            onIcs(text)
        },
        onError = ::showFailure,
    )
    Column(Modifier.fillMaxWidth()) {
        IosCalendarOverlayPreferences()
        SmallTitle(IosStrings.current.schedCalSectionIo)
        SettingsCard {
            ArrowPreference(
                title = IosStrings.current.schedCalImportIcsTitle,
                summary = IosStrings.current.schedCalImportIcsSummary,
                startAction = { SettingsIcon(Icons.Default.Upload, DzhzTheme.colors.accent) },
                onClick = pickIcs,
            )
            onExport?.let { ExportIcsPreference(it) }
        }
    }
}

/** 「在日程里显示系统日历」及细项。默认关，打开时才申请权限；权限被收回时开关显示为关。 */
@Composable
internal fun IosCalendarOverlayPreferences() {
    val preferences = IosCalendar.preferences
    val scope = rememberCoroutineScope()
    val tint = DzhzTheme.colors.accent
    var granted by remember { mutableStateOf(IosCalendar.hasPermission()) }
    var enabled by remember { mutableStateOf(preferences.enabled) }
    var widget by remember { mutableStateOf(preferences.showInWidget) }
    var agent by remember { mutableStateOf(preferences.shareWithAgent) }
    var hidden by remember { mutableStateOf(preferences.hiddenCalendars) }
    var calendars by remember { mutableStateOf<List<SystemCalendarSource>>(emptyList()) }
    val shown = enabled && granted

    // 用户可能刚从系统设置里改完权限回来
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = IosCalendar.hasPermission() }
    LaunchedEffect(shown) { calendars = if (shown) IosCalendar.sources() else emptyList() }

    fun commit(on: Boolean) {
        enabled = on
        preferences.enabled = on
    }

    fun turnOn() {
        scope.launch {
            if (IosCalendar.isBlocked()) {
                showBriefMessage(IosStrings.current.schedCalAllowToast)
                openInSafari(UIApplicationOpenSettingsURLString)
                return@launch
            }
            granted = IosCalendar.requestPermission()
            if (granted) commit(true) else showFailure(IosStrings.current.schedCalNoPermission)
        }
    }

    SmallTitle(IosStrings.current.schedCalSectionDisplay)
    SettingsCard {
        SwitchPreference(
            title = IosStrings.current.noticeShowCalendarTitle,
            summary = if (enabled && !granted) IosStrings.current.schedCalShowDenied else IosStrings.current.schedCalShowSummary,
            checked = shown,
            startAction = { SettingsIcon(Icons.Default.Event, tint) },
            onCheckedChange = { on -> if (on) turnOn() else commit(false) },
        )
        if (shown) {
            SwitchPreference(
                title = IosStrings.current.schedCalWidgetTitle,
                summary = IosStrings.current.schedCalWidgetSummary,
                checked = widget,
                startAction = { SettingsIcon(Icons.Default.Widgets, tint) },
                onCheckedChange = {
                    widget = it
                    preferences.showInWidget = it
                },
            )
            SwitchPreference(
                title = IosStrings.current.schedCalAgentTitle,
                summary = IosStrings.current.schedCalAgentSummary,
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
        SmallTitle(IosStrings.current.schedCalVisibleSection)
        SettingsCard {
            calendars.forEach { calendar ->
                SwitchPreference(
                    title = calendar.name,
                    summary = calendar.account.ifBlank { null },
                    checked = calendar.id !in hidden,
                    onCheckedChange = { on ->
                        hidden = if (on) hidden - calendar.id else hidden + calendar.id
                        preferences.hiddenCalendars = hidden
                    },
                )
            }
        }
    }
}
