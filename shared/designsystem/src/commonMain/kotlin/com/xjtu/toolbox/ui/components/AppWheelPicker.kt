package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.ui.glass.coui.CouiWheelDefaults
import com.xjtu.toolbox.ui.glass.coui.CouiWheelPicker
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 选数字的滚轮（时、分这类），颜色跟主题走。首尾相接；只有几个数时自动不循环。
 *
 * [label] 给读屏念这是哪一项（「小时」）；[formatter] 决定显示的字，默认补成两位。
 */
@Composable
fun AppWheelPicker(
    value: Int,
    onValueChange: (Int) -> Unit,
    range: IntRange,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    formatter: (Int) -> String = { it.toString().padStart(2, '0') },
) {
    val dark = LocalIsDarkTheme.current
    CouiWheelPicker(
        value = value.coerceIn(range),
        onValueChange = onValueChange,
        valueRange = range,
        label = label,
        modifier = modifier,
        enabled = enabled,
        formatter = formatter,
        dark = dark,
        colors = CouiWheelDefaults.colors(MiuixTheme.colorScheme.onSurface, dark),
    )
}
