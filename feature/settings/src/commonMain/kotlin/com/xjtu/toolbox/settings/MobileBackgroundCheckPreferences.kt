package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.SwitchPreference

internal class BackgroundCheckRow(
    val kind: ReminderKind,
    val summary: String,
    val icon: ImageVector,
    val color: Color,
) {
    fun summaryFor(separateLmsChannels: Boolean): String =
        if (kind == ReminderKind.LMS_MESSAGE && separateLmsChannels)
            summary + "；各类可在系统通知设置的「学堂消息」里单独关"
        else summary
}

internal val mobileBackgroundChecks = listOf(
    BackgroundCheckRow(ReminderKind.LIBRARY, "签到快超时、暂离未返座", Icons.Default.EventSeat, SettingsColors.Teal),
    BackgroundCheckRow(ReminderKind.SCHEDULE, "调课、停课、考前 3 天", Icons.Default.CalendarMonth, SettingsColors.Blue),
    BackgroundCheckRow(ReminderKind.SWIPE, "快下课仍未检测到刷卡记录时提醒", Icons.Default.Notifications, SettingsColors.Green),
    BackgroundCheckRow(ReminderKind.LMS, "作业截止前 48 小时未交", Icons.AutoMirrored.Filled.Assignment, SettingsColors.Indigo),
    BackgroundCheckRow(ReminderKind.LMS_MESSAGE, "作业退回、成绩、讨论回复、公告等", Icons.Default.Notifications, SettingsColors.Indigo),
    BackgroundCheckRow(ReminderKind.GRADE, "出分后推送课名，不显示分数", Icons.Default.Star, SettingsColors.Purple),
    BackgroundCheckRow(ReminderKind.CAMPUS_CARD, "预计可用不足 3 天（或低于 30 元）时提醒充值", Icons.Default.CreditCard, SettingsColors.Orange),
)

val mobileBackgroundCheckKinds: List<ReminderKind> = mobileBackgroundChecks.map { it.kind }

/** 开关只反映宿主已提交的状态。权限请求、落盘和排程交给宿主，社区收纳与本地待办不走这里。 */
@Composable
fun MobileBackgroundCheckPreferences(
    checked: (ReminderKind) -> Boolean,
    onCheckedChange: (ReminderKind, Boolean) -> Unit,
    permissionLauncher: @Composable ((Boolean) -> Unit) -> () -> Unit,
    separateLmsChannels: Boolean = false,
    ready: Boolean = true,
    restoresPermissionResult: Boolean = true,
    afterLmsDue: @Composable () -> Unit = {},
) {
    // Only launchers that restore a pending result may restore a disabled switch.
    var pending by if (restoresPermissionResult) rememberSaveable { mutableStateOf<String?>(null) }
        else androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
    val request = permissionLauncher { granted ->
        val kind = mobileBackgroundCheckKinds.firstOrNull { it.key == pending }
        pending = null
        if (kind != null) {
            onCheckedChange(kind, true)
            if (!granted) com.xjtu.toolbox.platform.showBriefMessage("未授予通知权限，提醒发不出来")
        }
    }
    SmallTitle("后台提醒")
    CouiSettingsCard {
        mobileBackgroundChecks.forEach { row ->
            SwitchPreference(
                title = row.kind.title,
                enabled = ready && pending == null,
                summary = row.summaryFor(separateLmsChannels),
                checked = checked(row.kind),
                startAction = { SettingsIcon(row.icon, row.color) },
                onCheckedChange = { enabled ->
                    if (!enabled) onCheckedChange(row.kind, false)
                    else if (pending == null) {
                        pending = row.kind.key
                        request()
                    }
                },
            )
            if (row.kind == ReminderKind.LMS) afterLmsDue()
        }
    }
}
