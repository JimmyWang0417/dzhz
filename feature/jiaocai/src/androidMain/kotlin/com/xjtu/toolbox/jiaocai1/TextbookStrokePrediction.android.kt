package com.xjtu.toolbox.jiaocai1

import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalView
import androidx.input.motionprediction.MotionEventPredictor

@Composable
internal actual fun rememberTextbookStrokePredictor(): TextbookStrokePredictor? {
    val view = LocalView.current
    return remember(view) { AndroidTextbookStrokePredictor(view) }
}

internal actual fun PointerEvent.platformStrokeCancelled(): Boolean? =
    motionEvent?.let { it.actionMasked == MotionEvent.ACTION_CANCEL }

private class AndroidTextbookStrokePredictor(private val view: View) : TextbookStrokePredictor {
    private var predictor: MotionEventPredictor? = null

    override fun reset() {
        predictor = null
    }

    override fun predict(event: PointerEvent, change: PointerInputChange, coordinates: LayoutCoordinates?): Offset? {
        val motion = event.motionEvent ?: return null
        if (motion.pointerCount != 1) {
            // 混入手掌或手指时，只用 Compose 提供的真实采样点。
            reset()
            return null
        }
        return try {
            if (motion.actionMasked == MotionEvent.ACTION_DOWN) {
                predictor = MotionEventPredictor.newInstance(view)
            }
            val active = predictor ?: return null
            active.record(motion)
            if (motion.actionMasked != MotionEvent.ACTION_MOVE || coordinates?.isAttached != true) return null
            val movement = change.position - change.previousPosition
            val distance = movement.getDistance()
            if (distance < 0.5f) return null
            val predicted = active.predict() ?: return null
            try {
                val horizon = predicted.eventTime - motion.eventTime
                if (horizon <= 0) return null
                // 预测用 View 像素；再转回批注页坐标，包含页面的缩放和平移。
                val screenPoint = Offset(predicted.x + motion.rawX - motion.x, predicted.y + motion.rawY - motion.y)
                val tail = coordinates.screenToLocal(screenPoint) - change.position
                if (!tail.x.isFinite() || !tail.y.isFinite() || tail.x * movement.x + tail.y * movement.y <= 0f) return null
                val scale = minOf(1f, 18f / horizon, 1.5f * distance / tail.getDistance())
                change.position + tail * scale
            } finally {
                predicted.recycle()
            }
        } catch (_: IllegalArgumentException) {
            // 厂商可能取消或重组事件流。预测失败时真实笔迹仍继续画。
            reset()
            null
        }
    }
}
