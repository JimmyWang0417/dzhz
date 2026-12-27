package com.xjtu.toolbox.ios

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
import com.xjtu.toolbox.ui.components.AppDropdownPreference
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.SwitchPreference
import kotlinx.coroutines.launch
import platform.UIKit.UIApplicationOpenNotificationSettingsURLString
import platform.UIKit.UIApplicationOpenSettingsURLString
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
    val summary: String,
    val icon: ImageVector,
    val color: Color,
    val needsPermission: Boolean = true,
)

private val campusRows = listOf(
    ReminderRow(ReminderKind.SCHEDULE, "调课、停课、换教室；考前 ${ReminderRules.EXAM_AHEAD_DAYS} 天、前一晚和考前 1 小时", Icons.Default.CalendarMonth, SettingsColors.Blue),
    ReminderRow(ReminderKind.LIBRARY, "签到快超时、暂离未返座；按查到预约的时刻推算", Icons.Default.EventSeat, SettingsColors.Teal),
    ReminderRow(ReminderKind.LMS, "作业截止前 ${ReminderRules.LMS_AHEAD_HOURS} 小时未交", Icons.AutoMirrored.Filled.Assignment, SettingsColors.Indigo),
    ReminderRow(ReminderKind.LMS_MESSAGE, "作业退回、成绩、讨论回复、公告等", Icons.Default.Notifications, SettingsColors.Indigo),
    ReminderRow(ReminderKind.GRADE, "出分后通知课名，不显示分数", Icons.Default.Star, SettingsColors.Purple),
    ReminderRow(ReminderKind.CAMPUS_CARD, "预计可用不足 3 天（或低于 30 元）时提醒充值", Icons.Default.CreditCard, SettingsColors.Orange),
)

private val communityRows = listOf(
    ReminderRow(ReminderKind.COMMUNITY_REPLY, "自己的帖子有新回复，只进消息收纳", Icons.Default.Forum, SettingsColors.Purple, needsPermission = false),
    ReminderRow(ReminderKind.COMMUNITY_MENTION, "帖子或评论里提到自己，只进消息收纳", Icons.Default.AlternateEmail, SettingsColors.Indigo, needsPermission = false),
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
                if (!allowed) showBriefMessage("通知权限未开启，请在系统设置中允许")
            }
            save()
            IosSignals.scheduleChanged()
        }
    }

    SmallTitle("通知与提醒")
    CouiSettingsCard {
        if (usable && !allowed) {
            ArrowPreference(
                title = "通知权限未开启",
                summary = if (IosNotify.denied) "前往系统设置允许通知" else "开启后才能收到以下提醒",
                startAction = { SettingsIcon(Icons.Default.NotificationsOff, SettingsColors.Pink) },
                onClick = {
                    if (IosNotify.denied) openInSafari(UIApplicationOpenNotificationSettingsURLString)
                    else commit(on = true, needsPermission = true) {}
                },
            )
        }
        AppDropdownPreference(
            title = "课前提醒",
            items = IosReminderOptions.CLASS_AHEAD_CHOICES.map { if (it == 0) "关闭" else "提前 $it 分钟" },
            selectedIndex = IosReminderOptions.CLASS_AHEAD_CHOICES.indexOf(ahead).coerceAtLeast(0),
            onSelectedIndexChange = { index ->
                val minutes = IosReminderOptions.CLASS_AHEAD_CHOICES[index]
                ahead = minutes
                commit(on = minutes > 0, needsPermission = true) { IosReminderOptions.classAheadMinutes = minutes }
            },
            summary = "节假日的课不提醒",
            enabled = usable,
            startAction = { SettingsIcon(Icons.Default.Alarm, SettingsColors.Green) },
        )
        SwitchPreference(
            title = "学校通知",
            summary = "新公告推送：${notice.sourceSummary()}",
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
                summary = row.summary,
                checked = switches[row.kind] == true,
                enabled = usable,
                startAction = { SettingsIcon(row.icon, row.color) },
                onCheckedChange = { on ->
                    switches[row.kind] = on
                    commit(on, row.needsPermission) { reminders.setEnabled(row.kind, on) }
                },
            )
            if (row.kind == ReminderKind.LMS_MESSAGE) {
                LmsReminderFilterPreference(read = { reminders.filterCompletedLms }, enabled = usable) {
                    reminders.filterCompletedLms = it
                }
            }
        }
    }
    Footnote(
        "课前、考试、待办和图书馆提醒按时发出。" +
            "调课、成绩、作业、学校通知和余额需要在后台联网查询，查询时间由 iOS 决定，可能延迟数小时；" +
            "关闭「后台 App 刷新」或从后台划掉应用后不再查询。",
    )
}

@Composable
private fun Footnote(text: String) = Text(
    text,
    style = MiuixTheme.textStyles.footnote1,
    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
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

    SmallTitle("系统日历")
    CouiSettingsCard {
        SwitchPreference(
            title = "在日程里显示系统日历",
            summary = if (enabled && !granted) "日历权限已关闭，请重新授权" else "合并显示系统日历中的日程；只读取，不修改",
            checked = enabled && granted,
            enabled = usable,
            startAction = { SettingsIcon(Icons.Default.Event, SettingsColors.Teal) },
            onCheckedChange = { on ->
                scope.launch {
                    if (on && !IosCalendar.requestPermission()) {
                        showBriefMessage("请在系统设置中允许访问日历")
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
                title = "主屏课表小组件也显示",
                checked = inWidget,
                startAction = { SettingsIcon(Icons.Default.Widgets, SettingsColors.Blue) },
                onCheckedChange = {
                    inWidget = it
                    preferences.showInWidget = it
                },
            )
            SwitchPreference(
                title = "让小岱读取系统日历",
                summary = "询问课表时，当天或本周的系统日程会发送给你配置的模型服务",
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
        SmallTitle("显示的日历")
        CouiSettingsCard {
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
