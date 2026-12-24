package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.ui.unit.Density
import kotlin.math.roundToInt

/** COUIChangeTextUtil.adaptFontSize；pixels 已完成 SP 转换取整，保留除缩放后的再次取整。 */
internal fun couiAdaptFontSize(pixels: Float, density: Density, smallestWidthDp: Int, maxScale: Float): Float {
    val dpi = (density.density * 160f).roundToInt()
    val scale = if (dpi == 300 || dpi == 296 || smallestWidthDp <= 210) 1f else density.fontScale
    return (pixels / scale).roundToInt() * scale.coerceAtMost(maxScale)
}
