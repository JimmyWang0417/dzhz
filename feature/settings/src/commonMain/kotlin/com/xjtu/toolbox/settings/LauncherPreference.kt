package com.xjtu.toolbox.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiPreferenceItem
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/** The launcher advertises whether it can edit the order. A fixed menu has no editor. */
@Composable
fun LauncherPreference(edit: (() -> Unit)? = null) {
    val title = "桌面快捷方式"
    val icon: @Composable () -> Unit = { SettingsIcon(Icons.Default.Apps, SettingsColors.Blue) }
    if (edit == null) {
        val names = AppServices.launcherDefaults.joinToString("、") { it.title }
        CouiPreferenceItem(title = title, icon = icon,
            summary = "长按桌面图标可打开$names。长按菜单不支持重新排序。")
    } else {
        ArrowPreference(title = title, summary = "长按桌面图标展开快捷方式", startAction = icon, onClick = edit)
    }
}

/** Shared editor dialog allowing the user to pick 1..[maxCount] launcher shortcuts. */
@Composable
fun LauncherShortcutEditor(
    services: List<AppService>,
    selectedIds: Set<String>,
    maxCount: Int = 4,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val serviceById = remember(services) { services.associateBy { it.route.id } }
    val chosen = remember(services, selectedIds, maxCount) {
        mutableStateListOf(
            *selectedIds.filter { it in serviceById }.take(maxCount).toTypedArray(),
        )
    }
    val ordered = remember(services) {
        val initialSelected = selectedIds.filter { it in serviceById }.mapNotNull { serviceById[it] }
        val rest = services.filter { it.route.id !in selectedIds }
        initialSelected + rest
    }
    val preview = chosen.mapNotNull { serviceById[it]?.title }.joinToString(" · ")

    WindowDialog(
        show = true,
        title = "桌面快捷方式",
        summary = "已选 ${chosen.size}/$maxCount 项（至少 1 项），长按桌面图标即可快捷打开",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (preview.isNotEmpty()) {
                Text(
                    text = preview,
                    color = MiuixTheme.colorScheme.primary,
                    style = MiuixTheme.textStyles.body2,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                ordered.forEach { service ->
                    val id = service.route.id
                    val checked = id in chosen
                    val canToggle = if (checked) chosen.size > 1 else chosen.size < maxCount
                    val toggle = {
                        if (canToggle) {
                            if (checked) chosen.remove(id) else chosen.add(id)
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = canToggle, onClick = toggle)
                            .alpha(if (checked || canToggle) 1f else 0.4f)
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            state = if (checked) ToggleableState.On else ToggleableState.Off,
                            onClick = toggle,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = service.title,
                                color = MiuixTheme.colorScheme.onSurface,
                                style = MiuixTheme.textStyles.body1,
                            )
                            if (service.subtitle.isNotBlank()) {
                                Text(
                                    text = service.subtitle,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    style = MiuixTheme.textStyles.body2,
                                )
                            }
                        }
                    }
                }
            }
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(
                    text = "保存",
                    onClick = { onSave(chosen.toList()) },
                    enabled = chosen.size in 1..maxCount,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
