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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.schedule.SystemCalendarPreferences
import com.xjtu.toolbox.schedule.SystemCalendarSource
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.SwitchPreference
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

enum class CalendarReadPermission { GRANTED, DENIED, OPEN_SETTINGS }

/** System access on hosts where listing other calendars requires a separate permission. */
interface CalendarReadHost {
    val preferences: SystemCalendarPreferences
    val supportsAgentCalendar: Boolean get() = false
    suspend fun hasReadPermission(): Boolean
    suspend fun requestRead(): CalendarReadPermission
    suspend fun requestAdditionalCalendars(): Boolean
    suspend fun sources(): List<SystemCalendarSource>
    fun openAppSettings() {}
}

@Composable
fun SystemCalendarReadPreferences(host: CalendarReadHost) {
    SystemCalendarPreferencesContent(
        preferences = host.preferences,
        initialPermission = false,
        hasPermission = host::hasReadPermission,
        calendarsForSelection = host::sources,
        rememberRequest = { result ->
            val scope = rememberCoroutineScope()
            val onResult by rememberUpdatedState(result)
            var requesting by remember(host) { mutableStateOf(false) }
            val request: () -> Unit = {
                if (!requesting) {
                    requesting = true
                    scope.launch {
                        try {
                            onResult(host.requestRead())
                        } finally {
                            requesting = false
                        }
                    }
                }
            }
            request
        },
        openAppSettings = host::openAppSettings,
        showWidgetPreference = true,
        showAgentPreference = host.supportsAgentCalendar,
        reviewAgentResults = host.supportsAgentCalendar,
        requestAdditionalCalendars = host::requestAdditionalCalendars,
    )
}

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
    // A platform that needs broader permission lists external calendars only after explicit opt-in.
    requestAdditionalCalendars: (suspend () -> Boolean)? = null,
    reviewAgentResults: Boolean = false,
) {
    var granted by remember(preferences) { mutableStateOf(initialPermission) }
    var enabled by remember(preferences) { mutableStateOf(preferences.enabled) }
    var widget by remember(preferences) { mutableStateOf(preferences.showInWidget) }
    var agent by remember(preferences) { mutableStateOf(preferences.shareWithAgent) }
    var hidden by remember(preferences) { mutableStateOf(preferences.hiddenCalendars) }
    var selected by remember(preferences) { mutableStateOf(preferences.selectedCalendars) }
    var requestingSources by remember(preferences) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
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
                else if (requestAdditionalCalendars != null) "默认读取本应用创建的日程，可另选其他系统日历"
                else "把手机日历各账户里的日程合进今日、「接下来」、周视图和首页的下一项；只读取，不会改动系统日历",
            checked = enabled && granted,
            startAction = { SettingsIcon(Icons.Default.Event, SettingsColors.Teal) },
            onCheckedChange = { on ->
                if (on && !granted) request() else commit(on)
            },
        )
        if (enabled && granted && requestAdditionalCalendars != null && calendars.isEmpty()) {
            ArrowPreference(
                title = "选择其他日历",
                summary = "系统会请求读取所有日历。这里只读取你勾选的日历和课表范围",
                enabled = !requestingSources,
                onClick = {
                    if (!requestingSources) {
                        requestingSources = true
                        scope.launch {
                            try {
                                if (!requestAdditionalCalendars()) {
                                    showBriefMessage("没有读取其他日历的权限")
                                } else {
                                    calendars = calendarsForSelection()
                                    if (calendars.isEmpty()) showBriefMessage("系统没有提供可选择的其他日历")
                                }
                            } finally {
                                requestingSources = false
                            }
                        }
                    }
                },
            )
        }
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
                summary = if (reviewAgentResults) {
                    "按天或按周查课表时，附上所选日程的标题、时间和地点。每次确认后才发给你配置的模型。"
                } else "问小岱课表时，当天或本周的系统日程会一起发给你配置的模型服务",
                checked = agent,
                startAction = { SettingsIcon(Icons.Default.SmartToy, SettingsColors.Blue) },
                onCheckedChange = {
                    preferences.shareWithAgent = it
                    agent = it
                },
            )
        }
    }
    val selectExplicitly = requestAdditionalCalendars != null
    if (enabled && granted && calendars.size >= (if (selectExplicitly) 1 else 2)) {
        SmallTitle("要显示的日历")
        CouiSettingsCard {
            calendars.forEach { calendar ->
                SwitchPreference(
                    title = calendar.name,
                    summary = calendar.account,
                    checked = if (selectExplicitly) calendar.id in selected else calendar.id !in hidden,
                    onCheckedChange = { on ->
                        if (selectExplicitly) {
                            selected = if (on) selected + calendar.id else selected - calendar.id
                            preferences.selectedCalendars = selected
                        } else {
                            hidden = if (on) hidden - calendar.id else hidden + calendar.id
                            preferences.hiddenCalendars = hidden
                        }
                    },
                )
            }
        }
    }
}
