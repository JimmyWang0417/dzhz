package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.Composable
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.SwitchPreference

@Composable
fun DynamicSchedulePreferenceContent(
    enabled: Boolean,
    canPost: Boolean,
    walkHint: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onWalkHintChange: (Boolean) -> Unit,
    openNotificationSettings: () -> Unit,
    timingSummary: String,
    openTimingSettings: (() -> Unit)? = null,
    grantedSettingsSummary: String = "可以单独关掉动态课程和日程的通知",
    available: Boolean = true,
    unavailableSummary: String? = null,
) {
    SmallTitle("动态通知")
    CouiSettingsCard {
        SwitchPreference(
            title = "动态课程与日程通知",
            summary = unavailableSummary ?: "在通知栏显示当前或下节日程倒计时",
            checked = enabled,
            startAction = { SettingsIcon(Icons.Default.EventNote, SettingsColors.Blue) },
            onCheckedChange = onEnabledChange,
            enabled = available || enabled,
        )
        if (enabled && available) {
            SwitchPreference(
                title = "跨楼时提醒出发",
                summary = "上一节和下一节不在一栋楼时，按步行时间提醒你该出发了",
                checked = walkHint,
                startAction = { SettingsIcon(Icons.Default.EventNote, SettingsColors.Green) },
                onCheckedChange = onWalkHintChange,
            )
            ArrowPreference(
                title = "准时切换通知",
                summary = timingSummary,
                startAction = { SettingsIcon(Icons.Default.Alarm, SettingsColors.Orange) },
                onClick = openTimingSettings ?: {},
                enabled = openTimingSettings != null,
            )
            ArrowPreference(
                title = "系统通知设置",
                summary = if (canPost) grantedSettingsSummary else "系统通知还没允许，现在没法展示",
                startAction = { SettingsIcon(Icons.Default.Notifications, SettingsColors.Teal) },
                onClick = openNotificationSettings,
            )
        }
    }
}
