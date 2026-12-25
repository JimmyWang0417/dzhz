package com.xjtu.toolbox.ui.glass.coui.menu

import android.graphics.Rect
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.round
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.SecureFlagPolicy

@Composable
internal actual fun rememberCouiHostWindow(): CouiHostWindow {
    val view = LocalView.current
    return remember(view) { ViewHostWindow(view) }
}

private class ViewHostWindow(private val view: View) : CouiHostWindow {
    override val visibleFrame: IntRect? get() = view.visibleWindowFrame()

    override fun originOf(coordinates: LayoutCoordinates): IntOffset {
        val onScreen = IntArray(2)
        val inWindow = IntArray(2)
        view.getLocationOnScreen(onScreen)
        view.getLocationInWindow(inWindow)
        // 系统会移动全窗口 Popup 以避让 Insets, 不能把请求的 (0, 0) 当作实际原点。
        return coordinates.positionOnScreen().round() - IntOffset(onScreen[0] - inWindow[0], onScreen[1] - inWindow[1])
    }
}

private fun View.visibleWindowFrame(): IntRect? {
    if (!isAttachedToWindow) return null
    val frame = Rect()
    getWindowVisibleDisplayFrame(frame)
    if (frame.isEmpty) return null
    val screenLocation = IntArray(2)
    val windowLocation = IntArray(2)
    getLocationOnScreen(screenLocation)
    getLocationInWindow(windowLocation)
    // 可见区域包含系统栏和 IME 避让, 必须与触点使用相同的窗口坐标。
    frame.offset(windowLocation[0] - screenLocation[0], windowLocation[1] - screenLocation[1])
    return IntRect(frame.left, frame.top, frame.right, frame.bottom)
}

@Composable
internal actual fun rememberTouchExploration(): () -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        val manager = context.getSystemService(AccessibilityManager::class.java);
        { manager?.isTouchExplorationEnabled == true }
    }
}

internal actual fun PopupProperties.withMenuInput(expanded: Boolean): PopupProperties {
    var flags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
    if (!expanded || !focusable) {
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
    }
    if (!expanded) {
        flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }
    if (securePolicy == SecureFlagPolicy.SecureOn) {
        flags = flags or WindowManager.LayoutParams.FLAG_SECURE
    }
    if (!clippingEnabled) {
        flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    }
    return PopupProperties(
        flags = flags,
        inheritSecurePolicy = securePolicy == SecureFlagPolicy.Inherit,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
        // 手势排除由菜单节点提供, 不能排除全窗口的系统返回手势。
        excludeFromSystemGesture = false,
        usePlatformDefaultWidth = false,
        windowType = windowType,
        windowToken = windowToken,
        // 本仓库的 Compose 1.12.1 的 PopupProperties 尚无 blurBehindRadius / scrimAlpha 参数;
        // 菜单不使用窗口级背景模糊与弹窗遮罩, 因此不转发这两项, 其余字段保持一致。
    )
}

internal actual fun Modifier.menuGestureExclusion(properties: PopupProperties): Modifier =
    if (properties.excludeFromSystemGesture) systemGestureExclusion() else this

internal actual val couiLayersAreRasterized: Boolean = true
