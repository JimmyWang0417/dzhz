package com.xjtu.toolbox.ui.glass.coui.menu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.round
import androidx.compose.ui.window.PopupProperties

@Composable
internal actual fun rememberCouiHostWindow(): CouiHostWindow {
    val window = LocalWindowInfo.current
    return remember(window) { SceneHostWindow(window) }
}

/** 弹窗和页面画在同一块画布上：整个窗口都能放，坐标也是同一套。 */
private class SceneHostWindow(private val window: WindowInfo) : CouiHostWindow {
    override val visibleFrame: IntRect?
        get() = window.containerSize.takeIf { it != IntSize.Zero }?.let { IntRect(IntOffset.Zero, it) }

    override fun originOf(coordinates: LayoutCoordinates): IntOffset = coordinates.positionInWindow().round()
}

@Composable
internal actual fun rememberTouchExploration(): () -> Boolean = NoTouchExploration

private val NoTouchExploration = { false }

internal actual fun PopupProperties.withMenuInput(expanded: Boolean): PopupProperties = PopupProperties(
    focusable = expanded && focusable,
    dismissOnBackPress = dismissOnBackPress,
    dismissOnClickOutside = dismissOnClickOutside,
    clippingEnabled = clippingEnabled,
)

internal actual fun Modifier.menuGestureExclusion(properties: PopupProperties): Modifier = this

internal actual val couiLayersAreRasterized: Boolean = false
