package com.xjtu.toolbox.ios

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.ReminderRules
import com.xjtu.toolbox.notification.ReminderState
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.schedule.SystemCalendarSource
import com.xjtu.toolbox.settings.LmsReminderFilterPreference
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import io.github.dzhz.ui.overlay.AppDropdownPreference
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import kotlinx.coroutines.launch
import platform.UIKit.UIApplicationOpenNotificationSettingsURLString
import platform.UIKit.UIApplicationOpenSettingsURLString
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 设置页「通知与提醒」和「系统日历」两组。开关与其他端存在同一处，默认值也一样。 */
@Composable
internal fun IosNoticeSection(workspace: IosWorkspace) {
    // 演示账号不发通知、不读系统日历，开关摆着但按不动
    val usable = workspace.demo == null
    NoticeSwitches(usable)
    SystemCalendarSwitches(usable)
}

/** 一行后台提醒。社区两项只进消息收纳，不需要通知权限。 */
private class ReminderRow(
    val kind: ReminderKind,
    val summary: () -> String,
    val icon: ImageVector,
    val color: Color,
    val needsPermission: Boolean = true,
)

private val campusRows = listOf(
    ReminderRow(ReminderKind.SCHEDULE, { IosStrings.current.noticeScheduleSummary(ReminderRules.EXAM_AHEAD_DAYS) }, Icons.Default.CalendarMonth, SettingsColors.Blue),
    ReminderRow(ReminderKind.LIBRARY, { IosStrings.current.noticeLibrarySummary }, Icons.Default.EventSeat, SettingsColors.Teal),
    ReminderRow(ReminderKind.LMS, { IosStrings.current.noticeLmsSummary(ReminderRules.LMS_AHEAD_HOURS) }, Icons.AutoMirrored.Filled.Assignment, SettingsColors.Indigo),
    ReminderRow(ReminderKind.LMS_MESSAGE, { IosStrings.current.noticeLmsMessageSummary }, Icons.Default.Notifications, SettingsColors.Indigo),
    ReminderRow(ReminderKind.GRADE, { IosStrings.current.noticeGradeSummary }, Icons.Default.Star, SettingsColors.Purple),
    ReminderRow(ReminderKind.CAMPUS_CARD, { IosStrings.current.noticeCardSummary }, Icons.Default.CreditCard, SettingsColors.Orange),
)

private val communityRows = listOf(
    ReminderRow(ReminderKind.COMMUNITY_REPLY, { IosStrings.current.noticeCommunityReplySummary }, Icons.Default.Forum, SettingsColors.Purple, needsPermission = false),
    ReminderRow(ReminderKind.COMMUNITY_MENTION, { IosStrings.current.noticeCommunityMentionSummary }, Icons.Default.AlternateEmail, SettingsColors.Indigo, needsPermission = false),
)

@Composable
private fun NoticeSwitches(usable: Boolean) {
    val notice = remember { NoticeWatchState() }
    val reminders = remember { ReminderState() }
    val scope = rememberCoroutineScope()
    var allowed by remember { mutableStateOf(IosNotify.allowed) }
    var noticeEnabled by remember { mutableStateOf(notice.enabled) }
    var ahead by remember { mutableStateOf(IosReminderOptions.classAheadMinutes) }
    val switches = remember {
        mutableStateMapOf<ReminderKind, Boolean>().apply {
            (campusRows + communityRows).forEach { put(it.kind, reminders.isEnabled(it.kind)) }
        }
    }
    // 去系统设置里改完权限回来，这里跟着变，排好的提醒也要补上或撤掉
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val now = IosNotify.refreshStatus()
            if (now != allowed) {
                allowed = now
                IosSignals.scheduleChanged()
            }
        }
    }

    /** 打开前先申请通知权限；没给也照样记下开关，权限补上后就能用。 */
    fun commit(on: Boolean, needsPermission: Boolean, save: () -> Unit) {
        scope.launch {
            if (on && needsPermission) {
                allowed = IosNotify.request()
                if (!allowed) showBriefMessage(IosStrings.current.noticePermissionDisabledToast)
            }
            save()
            IosSignals.scheduleChanged()
        }
    }

    SmallTitle(IosStrings.current.noticeSectionTitle)
    SettingsCard {
        if (usable && !allowed) {
            ArrowPreference(
                title = IosStrings.current.noticePermissionOffTitle,
                summary = if (IosNotify.denied) IosStrings.current.noticePermissionDeniedSummary else IosStrings.current.noticePermissionPromptSummary,
                startAction = { SettingsIcon(Icons.Default.NotificationsOff, SettingsColors.Pink) },
                onClick = {
                    if (IosNotify.denied) openInSafari(UIApplicationOpenNotificationSettingsURLString)
                    else commit(on = true, needsPermission = true) {}
                },
            )
        }
        AppDropdownPreference(
            title = IosStrings.current.noticeClassAheadTitle,
            items = IosReminderOptions.CLASS_AHEAD_CHOICES.map { if (it == 0) IosStrings.current.noticeOff else IosStrings.current.noticeMinutesAhead(it) },
            selectedIndex = IosReminderOptions.CLASS_AHEAD_CHOICES.indexOf(ahead).coerceAtLeast(0),
            onSelectedIndexChange = { index ->
                val minutes = IosReminderOptions.CLASS_AHEAD_CHOICES[index]
                ahead = minutes
                commit(on = minutes > 0, needsPermission = true) { IosReminderOptions.classAheadMinutes = minutes }
            },
            summary = IosStrings.current.noticeHolidaySkipSummary,
            enabled = usable,
            startAction = { SettingsIcon(Icons.Default.Alarm, SettingsColors.Green) },
        )
        SwitchPreference(
            title = IosStrings.current.noticeSchoolTitle,
            summary = IosStrings.current.noticeSchoolSummary(notice.sourceSummary()),
            checked = noticeEnabled,
            enabled = usable,
            startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Orange) },
            onCheckedChange = { on ->
                noticeEnabled = on
                commit(on, needsPermission = true) { notice.enabled = on }
            },
        )
        (campusRows + communityRows).forEach { row ->
            SwitchPreference(
                title = row.kind.title,
                summary = row.summary(),
                checked = switches[row.kind] == true,
                enabled = usable,
                startAction = { SettingsIcon(row.icon, row.color) },
                onCheckedChange = { on ->
                    switches[row.kind] = on
                    commit(on, row.needsPermission) { reminders.setEnabled(row.kind, on) }
                },
            )
            if (row.kind == ReminderKind.LMS) {
                LmsReminderFilterPreference(read = { reminders.filterCompletedLms }, enabled = usable) {
                    reminders.filterCompletedLms = it
                }
            }
        }
    }
    Footnote(
        IosStrings.current.noticeBgFootnote,
    )
}

@Composable
private fun Footnote(text: String) = Text(
    text,
    style = DzhzTheme.type.note,
    color = DzhzTheme.colors.muted,
    modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
)

/** 把系统日历合进日程显示。只读；往系统日历里写课表在日程页的「系统日历」里。 */
@Composable
private fun SystemCalendarSwitches(usable: Boolean) {
    val preferences = IosCalendar.preferences
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(IosCalendar.hasPermission()) }
    var enabled by remember { mutableStateOf(preferences.enabled) }
    var inWidget by remember { mutableStateOf(preferences.showInWidget) }
    var withAgent by remember { mutableStateOf(preferences.shareWithAgent) }
    var hidden by remember { mutableStateOf(preferences.hiddenCalendars) }
    var calendars by remember { mutableStateOf<List<SystemCalendarSource>>(emptyList()) }
    val shown = usable && enabled && granted
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { granted = IosCalendar.hasPermission() }
    }
    LaunchedEffect(shown) { calendars = if (shown) IosCalendar.sources() else emptyList() }

    SmallTitle(IosStrings.current.noticeSectionCalendar)
    SettingsCard {
        SwitchPreference(
            title = IosStrings.current.noticeShowCalendarTitle,
            summary = if (enabled && !granted) IosStrings.current.noticeShowCalendarDenied else IosStrings.current.noticeShowCalendarSummary,
            checked = enabled && granted,
            enabled = usable,
            startAction = { SettingsIcon(Icons.Default.Event, SettingsColors.Teal) },
            onCheckedChange = { on ->
                scope.launch {
                    if (on && !IosCalendar.requestPermission()) {
                        showBriefMessage(IosStrings.current.noticeCalendarAllowToast)
                        if (IosCalendar.isBlocked()) openInSafari(UIApplicationOpenSettingsURLString)
                        return@launch
                    }
                    granted = IosCalendar.hasPermission()
                    enabled = on
                    preferences.enabled = on
                }
            },
        )
        if (shown) {
            SwitchPreference(
                title = IosStrings.current.noticeWidgetCalendarTitle,
                checked = inWidget,
                startAction = { SettingsIcon(Icons.Default.Widgets, SettingsColors.Blue) },
                onCheckedChange = {
                    inWidget = it
                    preferences.showInWidget = it
                },
            )
            SwitchPreference(
                title = IosStrings.current.noticeAgentCalendarTitle,
                summary = IosStrings.current.noticeAgentCalendarSummary,
                checked = withAgent,
                startAction = { SettingsIcon(Icons.Default.SmartToy, SettingsColors.Blue) },
                onCheckedChange = {
                    withAgent = it
                    preferences.shareWithAgent = it
                },
            )
        }
    }
    if (calendars.size > 1) {
        SmallTitle(IosStrings.current.noticeVisibleCalendars)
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

internal fun iosAgentReminderSettings(): List<com.xjtu.toolbox.agent.AgentSetting.Edit> {
    val rows = campusRows + communityRows
    val state = ReminderState()
    return com.xjtu.toolbox.agent.agentReminderSettings(rows.map { it.kind }, state::isEnabled) { kind, enabled ->
        require(!enabled || rows.none { it.kind == kind && it.needsPermission } || IosNotify.refreshStatus()) {
            IosStrings.current.noticePermissionDisabledToast
        }
        state.setEnabled(kind, enabled)
        IosSignals.scheduleChanged()
    }
}
