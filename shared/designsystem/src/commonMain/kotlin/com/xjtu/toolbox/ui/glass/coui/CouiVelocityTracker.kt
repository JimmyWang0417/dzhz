package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates

/** 停住超过这么久再抬手就算没有速度，和系统的手势估速一样。 */
private const val StoppedMillis = 40L

/** 按窗口坐标估速，带上两帧之间的历史样本；抬手不作为重复的移动坐标参与。 */
internal class CouiVelocityTracker {
    private val tracker = VelocityTracker()
    private var lastMove = 0L

    fun add(change: PointerInputChange, coordinates: LayoutCoordinates, start: Boolean = false) {
        if (!change.previousPressed || start) tracker.resetTracking()
        if (!change.pressed) {
            if (change.uptimeMillis - lastMove > StoppedMillis) tracker.resetTracking()
            return
        }
        for (sample in change.historical) tracker.addPosition(sample.uptimeMillis, coordinates.localToWindow(sample.position))
        tracker.addPosition(change.uptimeMillis, coordinates.localToWindow(change.position))
        lastMove = change.uptimeMillis
    }

    /** 原厂释放速度使用像素/毫秒，再乘 0.3。 */
    fun releaseVelocity(): Offset {
        val velocity = tracker.calculateVelocity()
        return Offset(velocity.x, velocity.y) * (0.3f / 1000f)
    }
}
