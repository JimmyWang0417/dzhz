package com.xjtu.toolbox.ui.skin

import androidx.compose.runtime.Composable

/**
 * 把主题的颜色交给玻璃控件（底栏、顶栏按钮、菜单、搜索框）：它们自带一套固定配色，不读 MIUIX 的。
 * [tone] 为 null 时给它们原来那套。只有 Android 有这套玻璃，别的端直接画内容。
 */
@Composable
expect fun ProvideGlassColors(tone: SkinTone?, dark: Boolean, content: @Composable () -> Unit)
