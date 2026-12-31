package com.xjtu.toolbox.agent

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** 返回手势里小岱球什么时候离开边上：底栏没升起来之前不能先站过去。 */
class OrbTravelTest {
    private var depth by mutableFloatStateOf(1f)
    private var pulled by mutableStateOf(false)
    private var home by mutableStateOf(false)
    private val orb = OrbTravel({ depth }, { pulled }, { home })

    private class Frames(private val scope: TestScope) : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            delay(16)
            return onFrame(scope.testScheduler.currentTime * 1_000_000)
        }
    }

    private fun TestScope.settle(ms: Long) {
        Snapshot.sendApplyNotifications()
        runCurrent()
        advanceTimeBy(ms)
        Snapshot.sendApplyNotifications()
        runCurrent()
    }

    private fun play(test: TestScope.() -> Unit) = runTest {
        val job = backgroundScope.launch(Frames(this)) { orb.follow() }
        settle(32)
        test()
        job.cancel()
    }

    @Test
    fun `拖着返回时留在边上，拖到头也不落回底栏`() = play {
        pulled = true
        settle(32)
        for (to in listOf(0.6f, 0.2f, 0f)) {
            depth = to
            settle(100)
            assertEquals(1f, orb.value, "页面还剩 $to 时球离开了边上")
        }
    }

    @Test
    fun `确认返回后马上往底栏走，不等页面缩完`() = play {
        pulled = true
        settle(32)
        depth = 0.4f
        settle(100)
        // 导航库先出栈，手势要等页面收完尾才清掉
        home = true
        settle(48)
        assertTrue(orb.value in 0.5f..0.99f, "松手后应该刚离开边上，现在是 ${orb.value}")
        settle(1000)
        assertEquals(0f, orb.value)
        depth = 0f
        pulled = false
        settle(100)
        assertEquals(0f, orb.value)
    }

    @Test
    fun `反悔后还在边上，再打开别的页照常跟着转场`() = play {
        pulled = true
        settle(32)
        depth = 0.4f
        settle(100)
        pulled = false
        settle(48)
        assertEquals(1f, orb.value)
        depth = 1f
        settle(500)
        home = true
        depth = 0.5f
        settle(32)
        assertEquals(0.5f, orb.value, 0.001f)
    }
}
