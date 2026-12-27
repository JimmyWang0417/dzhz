package com.xjtu.toolbox.settings

import io.github.dzhz.ui.controls.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * 设置行的前置图标：**纯图标**，不带圆底，直接填调色板里的颜色。
 *
 * 尺寸对齐 COUI 设置项的 24dp 图标槽（图标本身 24dp，离文字多远由设置行来定）。
 */
@Composable
fun SettingsIcon(icon: ImageVector, color: Color) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = color)
}
