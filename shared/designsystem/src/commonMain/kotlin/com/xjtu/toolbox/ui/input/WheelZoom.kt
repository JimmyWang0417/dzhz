package com.xjtu.toolbox.ui.input

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.pow

/** 滚轮一格放大到多少倍。 */
private const val WHEEL_ZOOM_STEP = 1.15f

/** 把 `scrollDelta` 换算成滚轮格数：桌面和安卓本来就按格上报，浏览器报的是像素。 */
internal expect fun wheelNotches(delta: Float): Float

/**
 * 双指缩放在指针档的替代：Ctrl+滚轮（macOS 为 Command+滚轮；触控板的双指捏合系统也当作它送来）。
 * [onZoom] 拿到指针位置和这一下的倍率，以指针所在处为中心缩放由调用方做。不按 Ctrl 的滚轮留给页面滚动。
 */
@Composable
fun Modifier.onWheelZoom(onZoom: (center: Offset, factor: Float) -> Unit): Modifier {
    if (!LocalInputProfile.current.isPointer) return this
    val latest by rememberUpdatedState(onZoom)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val ctrl = event.keyboardModifiers.isCtrlPressed || event.keyboardModifiers.isMetaPressed
                if (event.type != PointerEventType.Scroll || !ctrl) continue
                val change = event.changes.first()
                if (change.isConsumed) continue
                latest(change.position, WHEEL_ZOOM_STEP.pow(-wheelNotches(change.scrollDelta.y)))
                change.consume()
            }
        }
    }
}
