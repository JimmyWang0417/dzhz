package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.ui.components.SwitchPreference

/** 消息页也使用此偏好，不依赖后台提醒开关或系统通知权限。 */
@Composable
fun LmsReminderFilterPreference(
    read: () -> Boolean,
    enabled: Boolean = true,
    showIcon: Boolean = true,
    save: (Boolean) -> Unit,
) {
    var checked by remember { mutableStateOf(read()) }
    SwitchPreference(
        title = "过滤已完成作业提醒",
        summary = "隐藏思源学堂已提交作业的截止提醒，退回重交或状态未知时仍提醒",
        checked = checked,
        enabled = enabled,
        startAction = if (showIcon) { { SettingsIcon(Icons.Outlined.FilterList, SettingsColors.Indigo) } } else null,
        onCheckedChange = {
            save(it)
            checked = it
        },
    )
}
