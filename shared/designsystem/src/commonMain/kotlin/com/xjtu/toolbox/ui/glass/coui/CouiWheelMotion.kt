// 移植自 COUI-Kit `picker/CouiWheelMotion.kt`（17.0.2，MPL 2.0，见 THIRD_PARTY_NOTICES.md）。
// 安卓的 Scroller 换成按帧时钟走的 [glide]，曲线、时长、甩动距离的算法不变。
package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 滚轮的位置、甩动和对齐；每跨过一格报一次 [onChange]。长度均为像素。 */
internal class CouiWheelMotion(
    private val scope: CoroutineScope,
    private val density: Float,
    initial: Int,
    val range: IntRange,
    wrap: Boolean,
    step: Float,
) {
    var step: Float = step
        private set
    private val count = range.last.toLong() - range.first.toLong() + 1L

    /** 三个及以下首尾相接会同屏出现两份，不循环。 */
    val wrap = wrap && count > 3L
    var value by mutableIntStateOf(initial)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    var onChange: (Int) -> Unit = {}

    /** 手指按着、还在滚或还没对齐。 */
    var busy by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var flinging = false
    private var touching = false
    private var controlled = initial
    private var lastDelta = 0
    private var dragRemainder = 0f

    /** 中间那格往下数第 [relative] 格显示什么；没有就是 null。 */
    fun display(relative: Int): Int? {
        val next = value.toLong() + relative
        return if (wrap) (range.first + (next - range.first).mod(count)).toInt()
        else next.takeIf { it in range.first..range.last }?.toInt()
    }

    fun sync(next: Int) {
        if (next == controlled) return
        controlled = next
        if (next != value) reset(next)
    }

    /** 对齐完了宿主还是别的值，说明没接受，退回去；拖动期间不管。 */
    fun reconcile(next: Int) {
        if (!busy && !touching && value != next) {
            value = next
            offset = 0f
        }
    }

    private fun stopAnimation() {
        job?.cancel()
        job = null
        flinging = false
    }

    fun stop() {
        touching = false
        stopAnimation()
        busy = false
    }

    fun reset(next: Int) { stop(); value = next; offset = 0f }

    /** 高度变了：旧的像素位移对不上新的行距，直接归位。 */
    fun resize(step: Float) {
        reset(controlled)
        this.step = step
    }

    /** 按下时停住正在滚的，保留当前位置。 */
    fun begin() {
        stopAnimation()
        touching = true
        busy = true
        dragRemainder = 0f
        lastDelta = 0
    }

    fun drag(delta: Float) {
        val total = dragRemainder + delta
        lastDelta = total.toInt()
        dragRemainder = total - lastDelta
        scroll(lastDelta)
    }

    private fun scroll(delta: Int) {
        if (!wrap && ((value == range.first && delta > 0 && offset + delta >= 0) ||
                (value == range.last && delta < 0 && offset + delta <= 0))) {
            offset = 0f
            return
        }
        offset += delta
        while (offset > step * .95f) {
            val next = display(-1) ?: run { offset = 0f; return }
            offset = (offset - step).toInt().toFloat()
            change(next)
        }
        while (offset < -step * .95f) {
            val next = display(1) ?: run { offset = 0f; return }
            offset = (offset + step).toInt().toFloat()
            change(next)
        }
    }

    private fun change(next: Int) {
        if (value != next) {
            value = next
            onChange(next)
        }
    }

    /** 上一步没走完又来一步：先把走了一半的那步算完。 */
    private fun alignInterruptedStep() {
        if (abs(offset) > step / 2f) display(if (offset > 0f) -1 else 1)?.let(::change)
        offset = 0f
    }

    fun canStep(direction: Int) = display(direction) != null

    /** 键盘、滚轮走一格；上一格还在走就不叠加，免得按住时越冲越远。 */
    fun nudge(direction: Int): Boolean {
        if (touching || !canStep(direction)) return false
        if (!flinging) tap(direction)
        return true
    }

    fun tap(direction: Int) {
        stopAnimation()
        alignInterruptedStep()
        if (display(direction) == null) {
            busy = touching
            return
        }
        flinging = true
        glide((-direction * step).toInt(), 300, FlingEasing)
    }

    /** 点按抬手：已经开始走的那一步走完，否则就地对齐。 */
    fun releaseTap() {
        touching = false
        if (job == null) settle()
    }

    fun end(velocity: Float, cancelled: Boolean) {
        touching = false
        if (cancelled || abs(velocity) <= 750f) {
            stopAnimation()
            settle()
            return
        }
        val speed = (velocity.coerceIn(-5000f, 5000f).toInt() * 1.6f).toInt()
        val physical = density * 160f * 386.0878f * .84f * ScrollFriction
        val logarithm = ln(abs(speed) * .35 / physical)
        val distance = physical * exp(DecelerationRate / (DecelerationRate - 1) * logarithm)
        val rounded = if (distance > step) distance - distance % step else distance % step
        val travel = if (speed < 0) -(rounded + lastDelta + (offset - lastDelta) % step)
            else rounded + lastDelta - (offset + lastDelta) % step
        val duration = (exp(logarithm / (DecelerationRate - 1)) * 1000).toInt()
        stopAnimation()
        flinging = true
        glide(travel.toInt(), (duration * 1.5f).toInt(), FlingEasing)
    }

    private fun settle() {
        var target = -offset.toInt()
        if (abs(target) > step / 2f) target += (if (target > 0) -step else step).toInt()
        if (target == 0) {
            stopAnimation()
            offset = 0f
            busy = touching
            return
        }
        stopAnimation()
        glide(target, 300, AdjustEasing)
    }

    private fun glide(distance: Int, millis: Int, easing: Easing) {
        busy = true
        job = scope.launch {
            val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
            val nanos = millis.coerceAtLeast(1) * 1_000_000f * scale
            val start = withFrameNanos { it }
            var previous = 0
            while (true) {
                val fraction = if (nanos <= 0f) 1f else (withFrameNanos { it } - start) / nanos
                val current = if (fraction >= 1f) distance else (easing.transform(fraction) * distance).roundToInt()
                scroll(current - previous)
                previous = current
                if (fraction >= 1f) break
            }
            job = null
            if (flinging) {
                flinging = false
                settle()
            } else {
                offset = 0f
                busy = touching
            }
        }
    }

    private companion object {
        val FlingEasing = CubicBezierEasing(0f, .23f, .1f, 1f)
        val AdjustEasing = CubicBezierEasing(0f, 0f, .4f, 1f)
        val DecelerationRate = ln(.78) / ln(.9)

        /** 安卓 `ViewConfiguration.getScrollFriction()`。 */
        const val ScrollFriction = .015f
    }
}
