package com.xjtu.toolbox.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.github.dzhz.ui.lists.SwitchPreference

/** 消息页也使用此偏好，不依赖后台提醒开关或系统通知权限。 */
@Composable
fun LmsReminderFilterPreference(
    read: () -> Boolean,
    enabled: Boolean = true,
    parentHasIcon: Boolean = true,
    save: (Boolean) -> Unit,
) {
    val strings = SettingsStrings.current
    var checked by remember { mutableStateOf(read()) }
    SwitchPreference(
        title = strings.lmsFilterCompletedTitle,
        summary = strings.lmsFilterCompletedSummary,
        checked = checked,
        enabled = enabled,
        modifier = Modifier.padding(start = 16.dp),
        startAction = if (parentHasIcon) {
            { SettingsIcon(Icons.Outlined.FilterList, SettingsColors.Indigo) }
        } else null,
        onCheckedChange = {
            save(it)
            checked = it
        },
    )
}
