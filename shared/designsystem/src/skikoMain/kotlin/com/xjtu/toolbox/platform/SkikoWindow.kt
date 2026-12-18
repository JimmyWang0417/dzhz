package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize

/** Optional native window capabilities. Desktop and browser windows are freely resizable. */
interface SkikoWindow {
    val useShortEdge: Boolean
    fun haptic(feel: com.xjtu.toolbox.ui.HapticFeel)
    fun setSystemBars(darkTheme: Boolean)
    fun acquireScreenOn(): () -> Unit
}

val LocalSkikoWindow = staticCompositionLocalOf<SkikoWindow?> { null }

internal fun IntSize.layoutWidth(useShortEdge: Boolean): Int =
    if (useShortEdge) minOf(width, height) else width

@Composable
actual fun smallestScreenWidthDp(): Int {
    val size = LocalWindowInfo.current.containerSize
    val width = size.layoutWidth(LocalSkikoWindow.current?.useShortEdge == true)
    return with(LocalDensity.current) { width.toDp().value.toInt() }
}

@Composable
actual fun KeepScreenOn(enabled: Boolean) {
    if (!enabled) return
    val window = LocalSkikoWindow.current ?: return
    DisposableEffect(window) {
        val release = window.acquireScreenOn()
        onDispose { release() }
    }
}
