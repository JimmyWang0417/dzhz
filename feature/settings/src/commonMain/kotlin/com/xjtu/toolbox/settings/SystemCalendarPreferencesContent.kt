package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.schedule.SystemCalendarPreferences
import com.xjtu.toolbox.schedule.SystemCalendarSource
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.SwitchPreference
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class CalendarReadPermission { GRANTED, DENIED, OPEN_SETTINGS }

@Composable
fun SystemCalendarPreferencesContent(
    preferences: SystemCalendarPreferences,
    initialPermission: Boolean,
    hasPermission: suspend () -> Boolean,
    calendarsForSelection: suspend () -> List<SystemCalendarSource>,
    rememberRequest: @Composable ((CalendarReadPermission) -> Unit) -> (() -> Unit),
    openAppSettings: () -> Unit,
    showWidgetPreference: Boolean,
    showAgentPreference: Boolean,
) {
    var granted by remember(preferences) { mutableStateOf(initialPermission) }
    var enabled by remember(preferences) { mutableStateOf(preferences.enabled) }
    var widget by remember(preferences) { mutableStateOf(preferences.showInWidget) }
    var agent by remember(preferences) { mutableStateOf(preferences.shareWithAgent) }
    var hidden by remember(preferences) { mutableStateOf(preferences.hiddenCalendars) }
    var calendars by remember(preferences) { mutableStateOf<List<SystemCalendarSource>>(emptyList()) }
    var permissionRevision by remember(preferences) { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        enabled = preferences.enabled
        permissionRevision++
    }
    LaunchedEffect(preferences, enabled, permissionRevision) {
        val currentPermission = hasPermission()
        currentCoroutineContext().ensureActive()
        granted = currentPermission
        calendars = emptyList()
        if (currentPermission && enabled) {
            val available = calendarsForSelection()
            currentCoroutineContext().ensureActive()
            calendars = available
        }
    }
    fun commit(on: Boolean) {
        preferences.enabled = on
        enabled = on
    }
    val request = rememberRequest { result ->
        granted = result == CalendarReadPermission.GRANTED
        permissionRevision++
        when (result) {
            CalendarReadPermission.GRANTED -> commit(true)
            CalendarReadPermission.OPEN_SETTINGS -> {
                showBriefMessage("请在应用权限里允许读取日历")
                openAppSettings()
            }
            CalendarReadPermission.DENIED -> showBriefMessage("没有日历权限，读不到系统日程")
        }
    }
    SmallTitle("系统日历")
    CouiSettingsCard {
        SwitchPreference(
            title = "在日程里显示系统日历",
            summary = if (enabled && !granted) "日历权限被收回了，打开开关重新授权"
                else "把手机日历各账户里的日程合进今日、「接下来」、周视图和首页的下一项；只读取，不会改动系统日历",
            checked = enabled && granted,
            startAction = { SettingsIcon(Icons.Default.Event, SettingsColors.Teal) },
            onCheckedChange = { on ->
                if (on && !granted) request() else commit(on)
            },
        )
        if (enabled && granted && showWidgetPreference) {
            SwitchPreference(
                title = "桌面课表小组件也显示",
                summary = "在桌面小组件中显示系统日程",
                checked = widget,
                startAction = { SettingsIcon(Icons.Default.Widgets, SettingsColors.Blue) },
                onCheckedChange = {
                    preferences.showInWidget = it
                    widget = it
                },
            )
        }
        if (enabled && granted && showAgentPreference) {
            SwitchPreference(
                title = "让小岱读系统日历",
                summary = "问小岱课表时，当天或本周的系统日程会一起发给你配置的模型服务",
                checked = agent,
                startAction = { SettingsIcon(Icons.Default.SmartToy, SettingsColors.Blue) },
                onCheckedChange = {
                    preferences.shareWithAgent = it
                    agent = it
                },
            )
        }
    }
    if (enabled && granted && calendars.size > 1) {
        SmallTitle("要显示的日历")
        CouiSettingsCard {
            calendars.forEach { calendar ->
                SwitchPreference(
                    title = calendar.name,
                    summary = calendar.account,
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
