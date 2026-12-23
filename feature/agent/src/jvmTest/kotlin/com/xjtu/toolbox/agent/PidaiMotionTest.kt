package com.xjtu.toolbox.agent

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.graphics.GraphicsLayerScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PidaiMotionTest {
    private val clock = BroadcastFrameClock()
    private var now = 0L

    private fun frames(n: Int) = repeat(n) { now += 16_000_000L; clock.sendFrame(now) }

    private fun PidaiMotion.scaleY(): Float = GraphicsLayerScope().let { with(this) { it.pose(1f, 100f) }; it.scaleY }

    @Test
    fun `落地被打断后恢复原样`() = runBlocking {
        val motion = PidaiMotion()
        val job = CoroutineScope(Dispatchers.Unconfined + clock).launch { motion.land() }
        frames(4)
        assertTrue("已经压扁", motion.scaleY() < 0.95f)
        job.cancelAndJoin()
        assertEquals(1f, motion.scaleY(), 1e-4f)
    }

    @Test
    fun `后一次落地不被前一次的收尾打断`() = runBlocking {
        val motion = PidaiMotion()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock)
        scope.launch { motion.land() }
        frames(3)
        val second = scope.launch { motion.land() }
        frames(4)
        assertTrue("还在播第二次", second.isActive && motion.scaleY() < 0.95f)
        frames(300)
        assertTrue(second.isCompleted)
        assertEquals(1f, motion.scaleY(), 1e-3f)
    }
}
