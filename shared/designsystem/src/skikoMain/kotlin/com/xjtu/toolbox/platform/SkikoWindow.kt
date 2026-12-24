package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.ui.HapticFeel

/** 可选的原生窗口能力；桌面端与浏览器窗口可自由缩放。 */
interface SkikoWindow {
    val useShortEdge: Boolean
    /** 固定使用物理屏幕短边（dp/pt）时返回该值（例如 iOS 分屏仍按设备类别判断）；否则按窗口尺寸计算。 */
    val screenShortEdgeDp: Int? get() = null
    fun haptic(feel: HapticFeel)
    fun setSystemBars(darkTheme: Boolean)
    fun acquireScreenOn(): () -> Unit
}

val LocalSkikoWindow = staticCompositionLocalOf<SkikoWindow?> { null }

/** 未显式提供 [LocalSkikoWindow] 时的平台默认窗口（例如 iOS UIKit 单窗口）。 */
internal expect fun defaultSkikoWindow(): SkikoWindow?

internal fun IntSize.layoutWidth(useShortEdge: Boolean): Int =
    if (useShortEdge) minOf(width, height) else width

@Composable
actual fun smallestScreenWidthDp(): Int {
    val window = LocalSkikoWindow.current ?: defaultSkikoWindow()
    window?.screenShortEdgeDp?.let { return it }
    val size = LocalWindowInfo.current.containerSize
    val width = size.layoutWidth(window?.useShortEdge == true)
    return with(LocalDensity.current) { width.toDp().value.toInt() }
}

@Composable
actual fun KeepScreenOn(enabled: Boolean) {
    if (!enabled) return
    val window = LocalSkikoWindow.current ?: defaultSkikoWindow() ?: return
    DisposableEffect(window) {
        val release = window.acquireScreenOn()
        onDispose { release() }
    }
}
