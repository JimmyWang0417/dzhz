package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** 组件没有外层主题时用的样式。 */
internal object Coui {
    val defaultStyle: CouiStyle = NativeCouiStyle
}

/** 可选适配模块仅解析主题默认值、适配内容作用域和提供最小交互尺寸。 */
interface CouiStyle {
    @Composable
    fun themeDefaults(dark: Boolean): CouiThemeDefaults

    @Composable
    fun ProvideContent(color: Color, textStyle: TextStyle?, mergeTextStyle: Boolean, content: @Composable () -> Unit)

    @Composable
    fun minimumInteractiveComponentSize(): Modifier
}

@Immutable
data class CouiThemeDefaults(
    val colorScheme: CouiColorScheme,
    val typography: CouiTypography = CouiTypography(),
    val materialTint: Color = Color.Transparent,
)

internal object NativeCouiStyle : CouiStyle {
    @Composable
    override fun themeDefaults(dark: Boolean) = CouiThemeDefaults(if (dark) CouiPresets.Dark else CouiPresets.Light)

    @Composable
    override fun ProvideContent(color: Color, textStyle: TextStyle?, mergeTextStyle: Boolean, content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalCouiContentColor provides if (color.isSpecified) color else CouiTheme.contentColor,
            LocalCouiTextStyle provides if (mergeTextStyle) LocalCouiTextStyle.current.merge(textStyle) else textStyle ?: TextStyle.Default,
            content = content,
        )
    }

    @Composable
    override fun minimumInteractiveComponentSize(): Modifier = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val width = maxOf(placeable.width, 48.dp.roundToPx())
        val height = maxOf(placeable.height, 48.dp.roundToPx())
        layout(width, height) {
            placeable.place(((width - placeable.width) / 2f).roundToInt(),
                ((height - placeable.height) / 2f).roundToInt())
        }
    }
}

@Composable
internal fun ProvideCouiContent(color: Color = Color.Unspecified, textStyle: TextStyle? = null,
    mergeTextStyle: Boolean = true,
    content: @Composable () -> Unit) {
    Coui.defaultStyle.ProvideContent(color, textStyle, mergeTextStyle, content)
}
