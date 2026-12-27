package com.xjtu.toolbox.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.SwitchPreference

/** 消息页也使用此偏好，不依赖后台提醒开关或系统通知权限。 */
@Composable
fun LmsReminderFilterPreference(
    read: () -> Boolean,
    enabled: Boolean = true,
    parentHasIcon: Boolean = true,
    save: (Boolean) -> Unit,
) {
    var checked by remember { mutableStateOf(read()) }
    SwitchPreference(
        title = "过滤已完成作业",
        summary = "也适用于学堂新消息。退回重交或状态不明时仍提醒",
        checked = checked,
        enabled = enabled,
        modifier = Modifier.padding(start = if (parentHasIcon) 56.dp else 16.dp),
        onCheckedChange = {
            save(it)
            checked = it
        },
    )
}
