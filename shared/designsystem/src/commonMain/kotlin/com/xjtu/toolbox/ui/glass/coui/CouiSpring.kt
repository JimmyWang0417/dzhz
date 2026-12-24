package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import kotlinx.coroutines.CoroutineScope

/** 普通 COUI 弹簧通道。运行中重定向保留速度，硬重置清除速度和动画内部状态。 */
internal class CouiSpring(
    scope: CoroutineScope,
    initial: Float,
    private val minimumChange: Float = 1f,
    private val onUpdate: () -> Unit = {},
) {
    private val position = mutableFloatStateOf(initial)
    private var onFrame: ((Float) -> Unit)? = null
    private var onEnd: (() -> Unit)? = null
    private val animation = CouiSpringAnimation(
        scope,
        initial,
        onEnd = { cancelled -> if (!cancelled) onEnd?.invoke() },
    ) { next, _ ->
        position.floatValue = next
        onFrame?.invoke(next)
        this.onUpdate()
    }

    val state: State<Float> get() = position
    val value: Float get() = position.floatValue
    val isRunning: Boolean get() = animation.isRunning
    val velocity: Float get() = animation.velocity

    /** 可选边界交给积分器；仅裁剪绘制结果会改变越界期间的速度和回弹时机。 */
    fun setBounds(minimum: Float, maximum: Float) {
        require(minimum.isFinite() && maximum.isFinite() && minimum <= maximum)
        animation.minValue = minimum
        animation.maxValue = maximum
    }

    fun animateTo(
        target: Float,
        response: Float,
        bounce: Float = 0f,
        minimumChange: Float = this.minimumChange,
        velocity: Float? = null,
        onFrame: ((Float) -> Unit)? = null,
        onEnd: (() -> Unit)? = null,
    ) {
        this.onFrame = onFrame
        this.onEnd = onEnd
        animation.dampingRatio = 1f - bounce
        animation.stiffness = couiStiffness(response)
        animation.minimumVisibleChange = minimumChange
        if (velocity != null) animation.velocity = velocity
        animation.animateTo(target)
    }

    fun snapTo(next: Float) {
        cancelComplete()
        animation.value = next
        position.floatValue = next
    }

    fun cancel() {
        onFrame = null
        onEnd = null
        animation.cancel()
    }

    fun cancelComplete() {
        cancel()
        animation.velocity = 0f
    }
}
