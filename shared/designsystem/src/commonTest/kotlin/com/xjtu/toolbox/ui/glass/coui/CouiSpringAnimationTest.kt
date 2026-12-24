package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.runtime.BroadcastFrameClock
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel

/** 弹簧要和原来 AndroidX 那套的行为一致，手感全靠这几条。 */
class CouiSpringAnimationTest {
    private val clock = BroadcastFrameClock()
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined + clock)
    private var time = 0L
    private val ends = mutableListOf<Boolean>()

    private fun spring(response: Float = 0.3f, damping: Float = 1f) =
        CouiSpringAnimation(scope, onEnd = { ends += it }) { _, _ -> }.apply {
            stiffness = couiStiffness(response)
            dampingRatio = damping
        }

    private fun frame(count: Int = 1) = repeat(count) {
        time += 16_000_000L
        clock.sendFrame(time)
    }

    @Test
    fun retargetingKeepsTheVelocity() {
        val spring = spring()
        spring.animateTo(100f)
        frame(6)
        val position = spring.value
        val velocity = spring.velocity
        assertTrue(position in 1f..99f && velocity > 100f, "已经跑起来了：$position，$velocity")
        // 目标改到身后：还得先往前冲一点才掉头，说明速度没被清掉
        spring.animateTo(0f)
        frame()
        assertTrue(spring.value > position, "改目标的那一帧仍在往前走")
        assertTrue(spring.velocity in 0f..velocity)
        frame(120)
        assertEquals(0f, spring.value)
    }

    @Test
    fun stopsExactlyOnTheTargetAndEndsOnce() {
        val spring = spring(damping = 0.6f)
        spring.animateTo(100f)
        frame(200)
        assertFalse(spring.isRunning)
        assertEquals(100f, spring.value)
        assertEquals(0f, spring.velocity)
        assertEquals(listOf(false), ends)
    }

    @Test
    fun smallerVisibleChangeRunsLonger() {
        fun frames(change: Float): Int {
            val spring = spring().apply { minimumVisibleChange = change }
            spring.animateTo(100f)
            var count = 0
            while (spring.isRunning) { frame(); count++ }
            return count
        }
        assertTrue(frames(0.001f) > frames(1f) + 5)
    }

    @Test
    fun cancellingIsNotAFinish() {
        val spring = spring()
        spring.animateTo(100f)
        frame(5)
        val position = spring.value
        val velocity = spring.velocity
        spring.cancel()
        frame(5)
        assertEquals(position, spring.value)
        assertEquals(velocity, spring.velocity, "取消保留速度，接着走才不会顿一下")
        assertEquals(listOf(true), ends)

        spring.animateTo(100f)
        scope.cancel()
        assertFalse(spring.isRunning)
        assertEquals(listOf(true, true), ends, "组合离开也算取消")
    }

    @Test
    fun boundsClampTheOvershoot() {
        val spring = spring(damping = 0.2f).apply { maxValue = 105f }
        var highest = 0f
        spring.animateTo(100f)
        repeat(300) { frame(); highest = maxOf(highest, spring.value) }
        assertEquals(105f, highest)
        assertEquals(100f, spring.value)
    }

    @Test
    fun canRestartFromItsOwnEndCallback() {
        lateinit var spring: CouiSpringAnimation
        var rounds = 0
        spring = CouiSpringAnimation(scope, onEnd = { if (rounds++ == 0) spring.animateTo(0f) }) { _, _ -> }
            .apply { stiffness = couiStiffness(0.2f) }
        spring.animateTo(100f)
        frame(200)
        assertEquals(2, rounds)
        assertTrue(abs(spring.value) < 0.001f)
    }

    @Test
    fun skipToEndFinishesOnTheNextFrame() {
        val spring = spring()
        spring.animateTo(100f)
        frame(3)
        spring.skipToEnd()
        frame()
        assertEquals(100f, spring.value)
        assertEquals(listOf(false), ends)
    }
}
