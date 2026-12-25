package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.components.SwitchPreference

data class BulletinQuietPreference(
    val checked: Boolean,
    val available: Boolean,
    val onCheckedChange: (Boolean) -> Unit,
    val openSceneSettings: (() -> Unit)? = null,
)

enum class ScheduleTiming(val summary: String) {
    EXACT("已经允许在课程和日程开始时切换"),
    APPROXIMATE("还没允许精确闹钟，后台切换可能晚一点，倒计时照常更新"),
    FOREGROUND("应用在前台时按课程时间切换，离开应用后系统会收起过期通知"),
    PROXY("前台动态刷新，离开应用后通过系统代理提醒覆盖未来 72 小时内最多 12 条日程"),
}

@Composable
fun DynamicSchedulePreferenceContent(
    controls: DynamicScheduleControls,
    canPost: Boolean,
    requestPermission: ((Boolean?) -> Unit) -> Unit,
    openNotificationSettings: () -> Unit,
    timing: ScheduleTiming,
    openTimingSettings: (() -> Unit)? = null,
    grantedSettingsSummary: String = "可以单独关掉动态课程和日程的通知",
    available: Boolean = true,
    bulletinQuiet: BulletinQuietPreference? = null,
) {
    val enabled = controls.enabled
    SmallTitle("动态通知")
    CouiSettingsCard {
        SwitchPreference(
            title = "动态课程与日程通知",
            summary = if (available) "在通知栏显示当前或下节日程倒计时" else "当前系统无法隐藏锁屏课程详情，暂无法启用",
            checked = enabled,
            startAction = { SettingsIcon(Icons.Default.EventNote, SettingsColors.Blue) },
            onCheckedChange = { controls.changeEnabled(it, canPost, requestPermission) },
            enabled = available || enabled,
        )
        if (enabled && available) {
            SwitchPreference(
                title = "跨楼时提醒出发",
                summary = "上一节和下一节不在一栋楼时，按步行时间提醒你该出发了",
                checked = controls.walkHint,
                startAction = { SettingsIcon(Icons.Default.EventNote, SettingsColors.Green) },
                onCheckedChange = controls::changeWalkHint,
            )
            ArrowPreference(
                title = "准时切换通知",
                summary = timing.summary,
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
    if (bulletinQuiet != null) {
        SmallTitle("应用内静默")
        CouiSettingsCard {
            SwitchPreference(
                title = "上课与在馆时静默",
                summary = if (bulletinQuiet.available) {
                    "课程和自建日程从开始前 3 分钟到结束后 3 分钟，以及确认在馆期间，熄屏时静默普通教务通知。重要提醒照常。"
                } else {
                    "当前系统不支持单条教务通知静默"
                },
                checked = bulletinQuiet.checked,
                onCheckedChange = bulletinQuiet.onCheckedChange,
                enabled = bulletinQuiet.available || bulletinQuiet.checked,
            )
            bulletinQuiet.openSceneSettings?.let { openScene ->
                ArrowPreference(
                    title = "系统情景模式（全局免打扰）",
                    summary = "先将课表同步到系统日历，再前往「设置 → 情景模式 → 学习模式 / 免打扰」添加定时、地点或日程条件，即可系统级静音来电与其他应用通知",
                    startAction = { SettingsIcon(Icons.Default.Tune, SettingsColors.Indigo) },
                    onClick = openScene,
                )
            }
        }
    }
}
