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
        SmallTitle("导入和导出")
        SettingsCard {
            ArrowPreference(
                title = "导入日历文件 (ICS)",
                summary = "存成本学期可编辑的自建日程；全天和跨天的跳过",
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
                showBriefMessage("请允许访问日历")
                openInSafari(UIApplicationOpenSettingsURLString)
                return@launch
            }
            granted = IosCalendar.requestPermission()
            if (granted) commit(true) else showFailure("没有日历权限，无法显示系统日程")
        }
    }

    SmallTitle("显示系统日历")
    SettingsCard {
        SwitchPreference(
            title = "在日程里显示系统日历",
            summary = if (enabled && !granted) "日历权限已关闭，打开开关重新授权" else "显示在今日、「接下来」、周视图和首页，不改动原日程",
            checked = shown,
            startAction = { SettingsIcon(Icons.Default.Event, tint) },
            onCheckedChange = { on -> if (on) turnOn() else commit(false) },
        )
        if (shown) {
            SwitchPreference(
                title = "小组件也显示",
                summary = "在桌面课表小组件中显示系统日程",
                checked = widget,
                startAction = { SettingsIcon(Icons.Default.Widgets, tint) },
                onCheckedChange = {
                    widget = it
                    preferences.showInWidget = it
                },
            )
            SwitchPreference(
                title = "允许小岱读取",
                summary = "询问课表时，相关的系统日程会发送给你配置的模型服务",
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
        SmallTitle("要显示的日历")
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
