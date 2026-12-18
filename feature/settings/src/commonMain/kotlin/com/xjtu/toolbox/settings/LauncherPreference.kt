package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.runtime.Composable
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiPreferenceItem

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
