// 移植自 COUI-Kit `progressbar/ConicProgressMotion.kt`、`motion/CouiSeekBarFling.kt`（17.0.2，MPL 2.0，见 THIRD_PARTY_NOTICES.md）。
// 只留跳转、拖动、惯性和按住变粗，播放锥光那部分没有搬。惯性按每帧的实际时长积分，不管屏幕多少赫兹都滑一样远。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 进度条的手势动画；进度一律是 0..1。[onPreview] 报途中的位置，停下或作废时报 null。 */
internal class CouiSeekMotion(private val scope: CoroutineScope, private val onPreview: (Float?) -> Unit) {
    private enum class Phase { Idle, Drag, Fling, Tap }

    private val press: CouiSpring = CouiSpring(scope, 0f, minimumChange = .001f) {
        // 点得再快也至少粗到一半再收
        if (releaseAfterExpansion && expansion >= .5f && expansion < 1f) release()
    }
    private var releaseAfterExpansion = false
    private val seek = CouiSpring(scope, 0f)
    private var phase by mutableStateOf(Phase.Idle)
    private var catchingUp = false
    private var fling: Job? = null

    /** 点了一下、或者甩出去还在滑：停稳后要做的事。 */
    private var settle: (() -> Unit)? = null

    val isDragging: Boolean get() = phase == Phase.Drag
    val expansion: Float get() = press.value.coerceIn(0f, 1f)

    /** 手势或动画途中的位置；没有时画宿主的进度。 */
    val position: Float? get() = if (phase == Phase.Idle) null else seek.value.coerceIn(0f, 1f)

    /** 系统关了动画。 */
    val still: Boolean get() = scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f

    fun expand() {
        releaseAfterExpansion = false
        press.animateTo(1f, response = .5f) { if (releaseAfterExpansion) release() }
    }

    fun release() {
        releaseAfterExpansion = press.isRunning && expansion < .5f
        if (!releaseAfterExpansion) press.animateTo(0f, response = .5f)
    }

    fun beginDrag(from: Float, target: Float) {
        cancelMotion()
        seek.snapTo(from)
        // 从别处按住开始拖：先追上手指，追上以后就跟手
        catchingUp = abs(target - from) > 1f / SeekUnits
        phase = Phase.Drag
        dragTo(target)
    }

    fun dragTo(target: Float) {
        if (phase != Phase.Drag) return
        val next = target.coerceIn(0f, 1f)
        if (catchingUp) {
            seek.animateTo(next, response = .15f, minimumChange = 1f / SeekUnits, onEnd = { catchingUp = false })
        } else seek.snapTo(next)
        onPreview(quantizeSeek(next))
    }

    /** 松手：慢的停在原处，快的带着惯性滑出去；停稳后交 [onEnd]。 */
    fun endDrag(target: Float, width: Float, speed: Float, onEnd: (Float) -> Unit) {
        if (phase != Phase.Drag) return
        if (abs(speed) < MinimumFlingSpeed || width <= 0f || still) {
            finish(target, onEnd)
            return
        }
        seek.snapTo(target)
        phase = Phase.Fling
        settle = { finish(quantizeSeek(seek.value), onEnd) }
        fling = scope.launch {
            var x = target * width
            var velocity = speed
            var last = withFrameNanos { it }
            while (abs(velocity) >= MinimumRestSpeed && x > 0f && x < width) {
                val now = withFrameNanos { it }
                val seconds = ((now - last) / 1_000_000_000f).coerceIn(0f, MaximumFrame)
                last = now
                velocity /= 1f + FlingDamping * seconds
                x = (x + velocity * seconds).coerceIn(0f, width)
                seek.snapTo(x / width)
                onPreview(quantizeSeek(seek.value))
            }
            fling = null
            finish(quantizeSeek(seek.value), onEnd)
        }
    }

    /** 点一下：平滑滑到 [target]，到了再交 [onEnd]。 */
    fun tap(current: Float, target: Float, width: Float, onEnd: (Float) -> Unit) {
        val from = position ?: current
        cancelMotion()
        if (from == target || width <= 0f) {
            finish(target, onEnd)
            return
        }
        seek.snapTo(from)
        phase = Phase.Tap
        settle = { finish(target, onEnd) }
        onPreview(target)
        seek.animateTo(target, response = .3f, minimumChange = 1f / width, onEnd = { finish(target, onEnd) })
    }

    /** 手势被打断：不跳转，回到宿主的进度。 */
    fun cancel() {
        if (phase == Phase.Idle) return
        cancelMotion()
        onPreview(null)
    }

    /** 进度条被收起：已经松手的照样跳过去，还拖着的不跳；宿主都要知道结束了，不然时间一直停着不走。 */
    fun dispose() {
        settle?.invoke() ?: cancel()
        press.cancel()
    }

    private fun finish(target: Float, onEnd: (Float) -> Unit) {
        // 先交给宿主再收预览：反过来会闪一帧旧进度
        onEnd(target)
        cancelMotion()
        onPreview(null)
    }

    private fun cancelMotion() {
        fling?.cancel()
        fling = null
        settle = null
        seek.cancelComplete()
        catchingUp = false
        phase = Phase.Idle
    }

    private companion object {
        const val FlingDamping = 15f
        const val MinimumFlingSpeed = 100f
        const val MinimumRestSpeed = 1f
        const val MaximumFrame = 1f / 20f
    }
}

private const val SeekUnits = 1000

internal fun quantizeSeek(progress: Float): Float = (progress * SeekUnits).roundToInt() / SeekUnits.toFloat()
