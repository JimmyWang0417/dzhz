// 移植自 COUI-Kit `switch/CouiSwitchDrag.kt`（17.0.2，MPL 2.0，见 THIRD_PARTY_NOTICES.md）。
package com.xjtu.toolbox.ui.glass.coui

import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope

/**
 * 开关拖动的双锚点弹簧；不持有 checked，也不提交业务值。
 * 原厂的阈值写的是像素，按 3.5 倍屏折成 dp（[density]），桌面和网页上才不会甩不过去；
 * 松手吸哪一头看手指拖到了哪，不看还在追手指的滑块，快速一划也切得过去。
 */
internal class CouiSwitchDrag(
    scope: CoroutineScope,
    private val travel: Float,
    density: Float,
    private val onPositionChanged: (Float) -> Unit,
    private val onAttached: () -> Unit,
) {
    private val horizontal = CouiSpring(scope, 0f)
    private val flingVelocity = CouiSwitchDefaults.flingVelocityDp * density
    private val startDistance = CouiSwitchDefaults.dragDistanceDp * density
    private var phase = Phase.Idle
    private var aim = 0f
    private var start = 0f
    private var downX = 0f
    private var deltaSatisfied = false

    val isActive: Boolean get() = phase != Phase.Idle

    fun begin(position: Float, x: Float) {
        horizontal.snapTo(position)
        start = position
        aim = position
        downX = x
        deltaSatisfied = false
        phase = Phase.Drag
    }

    fun dragTo(x: Float) {
        if (phase != Phase.Drag) return
        deltaSatisfied = deltaSatisfied || abs(x - downX) >= startDistance
        // 只限制目标，不截断弹簧当前位置
        val target = (start + x - downX).coerceIn(0f, travel)
        aim = target
        val distance = abs(target - horizontal.value)
        // 两级启动阈值照原厂；停稳后重新启动不继承旧速度
        if (distance >= .01f && (horizontal.isRunning || distance >= 1f)) {
            horizontal.animateTo(target, CouiSwitchDefaults.dragResponse, CouiSwitchDefaults.dragBounce,
                velocity = if (horizontal.isRunning) null else 0f, onFrame = onPositionChanged)
        }
    }

    fun attach(velocity: Float) {
        if (phase != Phase.Drag) return
        val position = horizontal.value
        // 等距时保留第一个锚点
        var target = if (aim <= travel - aim) 0f else travel
        if (abs(velocity) >= flingVelocity && deltaSatisfied) target = if (velocity > 0f) travel else 0f
        cancel()
        phase = Phase.Attach
        if (abs(target - position) < 1f) {
            finishAttachment()
            return
        }
        horizontal.animateTo(target, CouiSwitchDefaults.attachResponse, CouiSwitchDefaults.attachBounce,
            velocity = velocity.coerceIn(-flingVelocity, flingVelocity),
            onFrame = onPositionChanged, onEnd = ::finishAttachment)
    }

    fun cancel() {
        phase = Phase.Idle
        horizontal.cancelComplete()
    }

    private fun finishAttachment() {
        if (phase != Phase.Attach || horizontal.isRunning) return
        phase = Phase.Idle
        onAttached()
    }

    private enum class Phase { Idle, Drag, Attach }
}
