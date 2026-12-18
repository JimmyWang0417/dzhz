package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val MobileBandFadeHeight = 76.dp
internal val MobileBandBlurRadius = 10.8.dp

/**
 * 叠在渐进模糊上的连续渐变底色（参考 MIUIX `TopAppBarBandBrush` 的五次 smootherstep 曲线）：
 * 颜色跟随当前主题页面背景色，浅色通透不发灰、深色沉稳；在底部 [fadeHeight] 区间用
 * C2 连续的 `6t⁵ - 15t⁴ + 10t³` 平滑归零，一阶与二阶导数在两端均为 0，下沿无硬边与接缝。
 */
private const val BandMaxAlpha = 0.46f
private const val BandEdgeRatio = 0.42f
private const val TintStops = 14

/** Ken Perlin 五次 smootherstep：两端一阶、二阶导数皆为 0，视觉过渡最柔和。 */
private fun smootherStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * x * (x * (x * 6f - 15f) + 10f)
}

internal fun Modifier.mobileTopBarTint(bandColor: Color, fadeHeight: Dp = MobileBandFadeHeight) = drawWithCache {
    if (size.height <= 0f) return@drawWithCache onDrawBehind { }
    val fade = (fadeHeight.toPx()).coerceAtMost(size.height)
    val edge = ((size.height - fade) / size.height).coerceIn(0f, 1f)
    val stops = ArrayList<Pair<Float, Color>>(TintStops * 2 + 1)
    for (i in 0 until TintStops) {
        val t = i / TintStops.toFloat()
        val s = smootherStep(t)
        val alpha = BandMaxAlpha * (1f - (1f - BandEdgeRatio) * s)
        stops += t * edge to bandColor.copy(alpha = alpha)
    }
    for (i in 0..TintStops) {
        val t = i / TintStops.toFloat()
        val fadeOut = 1f - smootherStep(t)
        stops += edge + (1f - edge) * t to bandColor.copy(alpha = BandMaxAlpha * BandEdgeRatio * fadeOut)
    }
    val brush = Brush.verticalGradient(colorStops = stops.toTypedArray(), startY = 0f, endY = size.height)
    onDrawBehind { drawRect(brush) }
}
