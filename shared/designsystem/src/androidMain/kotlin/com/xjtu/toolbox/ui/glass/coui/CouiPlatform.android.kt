package com.xjtu.toolbox.ui.glass.coui

import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.util.DisplayMetrics
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.node.requireView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import kotlin.math.min
import kotlin.math.roundToInt

internal actual val Canvas.couiRunsShaders: Boolean get() = nativeCanvas.isHardwareAccelerated

internal actual fun PointerEvent.isFromPlatform(): Boolean = motionEvent != null

@Composable
internal actual fun displayRefreshRate(): Float =
    checkNotNull(LocalView.current.display) { "无法读取分类栏所在显示器" }.refreshRate

@Composable
internal actual fun rememberDisplayShortSideDp(): Lazy<Float> {
    val view = LocalView.current
    // 只在换屏、折叠时变，不必每次重建都问一遍系统
    return remember(view, LocalConfiguration.current) {
        lazy(LazyThreadSafetyMode.NONE) {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            checkNotNull(view.display).getRealMetrics(metrics)
            min(metrics.widthPixels, metrics.heightPixels) / metrics.density
        }
    }
}

internal actual fun Modifier.Node.observePreDraw(onPreDraw: () -> Unit): () -> Unit {
    val view = requireView()
    val observer = view.viewTreeObserver
    val listener = ViewTreeObserver.OnPreDrawListener { onPreDraw(); true }
    observer.addOnPreDrawListener(listener)
    return { (observer.takeIf { it.isAlive } ?: view.viewTreeObserver).removeOnPreDrawListener(listener) }
}

@Composable
internal actual fun couiSystemFontWeight(weight: Int): Int {
    val adjustment = LocalConfiguration.current.fontWeightAdjustment
    return if (adjustment == Configuration.FONT_WEIGHT_ADJUSTMENT_UNDEFINED) weight else (weight + adjustment).coerceIn(1, 1000)
}

internal actual fun couiPlatformTextStyle(includeFontPadding: Boolean): PlatformTextStyle? =
    PlatformTextStyle(includeFontPadding = includeFontPadding)

internal actual fun couiTextStyle(
    family: String, weight: Int, pixels: Float, lineSpacing: Float, includeFontPadding: Boolean, density: Density,
): TextStyle {
    val typeface = Typeface.create(Typeface.create(family, Typeface.NORMAL), weight, false)
    val metrics = Paint().apply { this.typeface = typeface; textSize = pixels }.fontMetricsInt
    val base = metrics.descent - metrics.ascent
    // lineSpacingMultiplier 作用于 ascent/descent；额外间距在行下方，末行不加。
    val height = base + (base * (lineSpacing - 1f)).roundToInt()
    return TextStyle(fontFamily = FontFamily(typeface), fontWeight = FontWeight(weight), fontSynthesis = FontSynthesis.None,
        fontSize = with(density) { pixels.toSp() }, lineHeight = with(density) { height.toFloat().toSp() },
        platformStyle = couiPlatformTextStyle(includeFontPadding),
        lineHeightStyle = LineHeightStyle(alignment = LineHeightStyle.Alignment.Top,
            trim = LineHeightStyle.Trim.LastLineBottom, mode = LineHeightStyle.Mode.Minimum))
}
