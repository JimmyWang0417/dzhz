package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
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
import com.xjtu.toolbox.platform.showFailure
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.schedule.SystemCalendarPreferences
import com.xjtu.toolbox.schedule.SystemCalendarSource
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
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
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            showFailure(SettingsStrings.current.calendarReadFailed)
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
    var notifyEmpty by remember(preferences) { mutableStateOf(false) }
    var requestingSources by remember(preferences) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var calendars by remember(preferences) { mutableStateOf<List<SystemCalendarSource>>(emptyList()) }
    var permissionRevision by remember(preferences) { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        enabled = preferences.enabled
        permissionRevision++
    }
    LaunchedEffect(preferences, enabled, permissionRevision, requestingSources) {
        if (requestingSources) return@LaunchedEffect
        try {
            val currentPermission = hasPermission()
            currentCoroutineContext().ensureActive()
            granted = currentPermission
            val available = if (currentPermission && enabled) calendarsForSelection() else emptyList()
            currentCoroutineContext().ensureActive()
            calendars = available
            if (notifyEmpty && currentPermission && enabled && available.isEmpty()) {
                showBriefMessage(SettingsStrings.current.systemCalendarPreferencesContentNoAdditionalCalendarsAvailable)
            }
            notifyEmpty = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            notifyEmpty = false
            granted = false
            calendars = emptyList()
            showFailure(SettingsStrings.current.calendarReadFailed)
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
                showBriefMessage(SettingsStrings.current.settingsSyscalAllowRead)
                openAppSettings()
            }
            CalendarReadPermission.DENIED -> showFailure(SettingsStrings.current.settingsSyscalNoPerm)
        }
    }
    SmallTitle(SettingsStrings.current.noticeSectionCalendar)
    SettingsCard {
        SwitchPreference(
            title = SettingsStrings.current.noticeShowCalendarTitle,
            summary = if (enabled && !granted) SettingsStrings.current.settingsSyscalRevoked
                else if (requestAdditionalCalendars != null) SettingsStrings.current.systemCalendarPreferencesContentReadEventsCreatedAppDefault
                else SettingsStrings.current.systemCalendarPreferencesContentShowDeviceCalendarEventsToday,
            checked = enabled && granted,
            startAction = { SettingsIcon(Icons.Default.Event, SettingsColors.Teal) },
            onCheckedChange = { on ->
                if (on && !granted) request() else commit(on)
            },
        )
        if (enabled && granted && requestAdditionalCalendars != null && calendars.isEmpty()) {
            ArrowPreference(
                title = SettingsStrings.current.systemCalendarPreferencesContentSelectOtherCalendars,
                summary = SettingsStrings.current.systemCalendarPreferencesContentSystemRequestsAccessAllCalendars,
                enabled = !requestingSources,
                onClick = {
                    if (!requestingSources) {
                        requestingSources = true
                        scope.launch {
                            try {
                                if (!requestAdditionalCalendars()) {
                                    showFailure(SettingsStrings.current.systemCalendarPreferencesContentNoPermissionReadOtherCalendars)
                                } else {
                                    notifyEmpty = true
                                    permissionRevision++
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                showFailure(SettingsStrings.current.calendarReadFailed)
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
                title = SettingsStrings.current.settingsSyscalWidgetTitle,
                summary = SettingsStrings.current.settingsSyscalWidgetDesc,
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
                title = SettingsStrings.current.settingsSyscalAgentTitle,
                summary = if (reviewAgentResults) {
                    SettingsStrings.current.systemCalendarPreferencesContentIncludeTitlesTimesLocationsSelected
                } else SettingsStrings.current.settingsSyscalAgentDesc,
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
        SmallTitle(SettingsStrings.current.settingsSyscalPickGroup)
        SettingsCard {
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
