package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlin.math.PI
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * COUI 的弹簧。行为逐条照 `androidx.dynamicanimation` 1.1.0 的 `SpringAnimation`（COUI 原本用它，只有安卓版）：
 * 逐帧积分、改目标时接着原来的速度走、越界钳住、足够接近目标且足够慢才算停。
 * 每一帧的闭式解用 Compose 的 [FloatSpringSpec]，两边是同一套公式。
 *
 * 由 [scope] 的帧时钟推进（`rememberCoroutineScope()`），scope 取消时停在当前位置。只在主线程用。
 */
internal class CouiSpringAnimation(
    private val scope: CoroutineScope,
    initial: Float = 0f,
    /** 参数是「是不是被取消的」：到达目标为 false，[cancel] 或 scope 取消为 true。 */
    private val onEnd: (cancelled: Boolean) -> Unit = {},
    private val onUpdate: (value: Float, velocity: Float) -> Unit,
) {
    /** 当前位置；运行中改它等于把弹簧挪到那里，速度不变。 */
    var value = initial

    /** 每秒走多少。取消时保留，到达目标时归零。 */
    var velocity = 0f
    var dampingRatio = 1f
    var stiffness = 1500f

    /** 这么小的变化看不出来，用来定停止阈值；运行中改要到下一次起步才生效。 */
    var minimumVisibleChange = 1f
    var minValue = -Float.MAX_VALUE
    var maxValue = Float.MAX_VALUE

    var isRunning = false
        private set

    private var target = initial
    private var pendingTarget: Float? = null
    private var endRequested = false
    private var restThreshold = 0f
    private var lastFrameMillis = NotStarted
    private var job: Job? = null

    // 结束回调里可以立刻重新起步：旧的那一轮靠它认出自己已经过时
    private var session = 0

    fun animateTo(target: Float) {
        if (isRunning) {
            pendingTarget = target
            return
        }
        this.target = target
        value = value.coerceIn(minValue, maxValue)
        restThreshold = abs(minimumVisibleChange * 0.75f)
        lastFrameMillis = NotStarted
        endRequested = false
        isRunning = true
        val mine = ++session
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                while (isRunning && session == mine) {
                    val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                    withFrameNanos { if (isRunning && session == mine) advance(it / 1_000_000L, scale) }
                }
            } finally {
                if (isRunning && session == mine) end(cancelled = true)
            }
        }
    }

    /** 停在当前位置，保留速度；还没生效的目标作废。 */
    fun cancel() {
        if (!isRunning) return
        val running = job
        end(cancelled = true)
        running?.cancel()
    }

    /** 下一帧直接到终点，算正常结束。 */
    fun skipToEnd() {
        if (isRunning) endRequested = true
    }

    private fun advance(frameMillis: Long, durationScale: Float) {
        if (lastFrameMillis == NotStarted) {
            lastFrameMillis = frameMillis
            onUpdate(value, velocity)
            return
        }
        // 动画关掉（缩放为 0）时一步走到头
        val elapsed = if (durationScale == 0f) Int.MAX_VALUE.toLong()
            else ((frameMillis - lastFrameMillis) / durationScale).toLong()
        lastFrameMillis = frameMillis
        val next = pendingTarget
        pendingTarget = null
        val finished = if (endRequested) {
            if (next != null) target = next
            true
        } else {
            if (next != null) {
                // 不知道目标是这一帧里什么时候改的，按前半帧旧目标、后半帧新目标算
                step(elapsed / 2)
                target = next
                step(elapsed / 2)
            } else {
                step(elapsed)
            }
            value = value.coerceIn(minValue, maxValue)
            abs(velocity) < restThreshold * VelocityThresholdMultiplier && abs(value - target) < restThreshold
        }
        if (finished) {
            endRequested = false
            value = target.coerceIn(minValue, maxValue)
            velocity = 0f
        }
        val mine = session
        onUpdate(value, velocity)
        if (finished && isRunning && session == mine) end(cancelled = false)
    }

    private fun step(millis: Long) {
        val spec = spec()
        val nanos = millis * 1_000_000L
        val nextValue = spec.getValueFromNanos(nanos, value, target, velocity)
        velocity = spec.getVelocityFromNanos(nanos, value, target, velocity)
        value = nextValue
    }

    private var cachedSpec: FloatSpringSpec? = null
    private fun spec(): FloatSpringSpec =
        cachedSpec?.takeIf { it.dampingRatio == dampingRatio && it.stiffness == stiffness }
            ?: FloatSpringSpec(dampingRatio, stiffness).also { cachedSpec = it }

    private fun end(cancelled: Boolean) {
        isRunning = false
        endRequested = false
        pendingTarget = null
        onEnd(cancelled)
    }

    private companion object {
        const val NotStarted = Long.MIN_VALUE

        /** 位置阈值换成速度阈值：一帧（16ms）里走不完一个位置阈值才算慢。 */
        const val VelocityThresholdMultiplier = 1000f / 16f
    }
}

/** COUI 用「响应时间」描述弹簧快慢，换成刚度。 */
internal fun couiStiffness(response: Float): Float = ((2.0 * PI / response) * (2.0 * PI / response)).toFloat()
