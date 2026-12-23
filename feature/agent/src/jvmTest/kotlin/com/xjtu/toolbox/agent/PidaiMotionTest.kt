package com.xjtu.toolbox.agent

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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

    @Test
    fun `歪着身子晃停时不跳`() = runBlocking {
        val motion = PidaiMotion()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock)
        scope.launch { motion.grab() }
        frames(1)
        motion.drag(Offset(20f, 0f))
        frames(2)
        motion.release()
        // 脚底中心在图层里的位置，由支点、旋转、位移算出来；头顶同理
        fun head(): Offset {
            val layer = Layer(Size(100f, 100f))
            with(motion) { layer.pose(feet = 0.9f, reach = 80f, lean = -14f) }
            val angle = Math.toRadians(layer.rotationZ.toDouble())
            val pivot = layer.transformOrigin.pivotFractionY * 100f
            val y = (12f - pivot) * layer.scaleY
            return Offset((-y * kotlin.math.sin(angle)).toFloat() + layer.translationX, pivot + (y * kotlin.math.cos(angle)).toFloat() + layer.translationY)
        }
        var last = head()
        var largest = 0f
        repeat(200) {
            frames(1)
            val now = head()
            largest = maxOf(largest, (now - last).getDistance())
            last = now
        }
        assertTrue("相邻两帧头顶最多挪 $largest", largest < 3f)
    }

    @Test
    fun `飞到边上起步带着松手的速度且不冲过头`() {
        val path = PidaiFlight(Offset(200f, 800f), Offset(900f, 700f), Offset(2_000f, -300f), hop = 100f)
        assertEquals(Offset(200f, 800f), path.at(0f))
        assertEquals(900f, path.at(1f).x, 1e-3f)
        assertEquals(700f, path.at(1f).y, 1e-3f)
        val dt = 0.001f
        assertEquals(2_000f, (path.at(dt).x - 200f) / (dt * path.seconds), 40f)
        var x = 200f
        for (i in 1..100) {
            val next = path.at(i / 100f).x
            assertTrue("一直往边上走", next >= x - 1e-3f && next <= 900.01f)
            x = next
        }
    }

    @Test
    fun `戳左边往右歪，戳右边往左歪，最后站正`() {
        for (side in listOf(-1f, 1f)) {
            val motion = PidaiMotion()
            CoroutineScope(Dispatchers.Unconfined + clock).launch { motion.shove(Offset(side, 0f)) }
            fun tilt() = Layer(Size(100f, 100f)).also { with(motion) { it.pose(1f, 100f) } }.rotationZ
            frames(5)
            assertTrue("戳 $side 歪了 ${tilt()}", tilt() * side < -3f)
            frames(400)
            assertEquals(0f, tilt(), 0.1f)
        }
    }

    @Test
    fun `匀速拖着垂直，急停才甩，停稳了垂着不动也不蹬`() {
        val motion = PidaiMotion()
        CoroutineScope(Dispatchers.Unconfined + clock).launch { motion.grab() }
        fun tilt() = Layer(Size(100f, 100f)).also { with(motion) { it.pose(1f, 100f) } }.rotationZ
        frames(1)
        assertEquals(PidaiBeat.STRUGGLE, motion.stance)
        repeat(200) { motion.drag(Offset(8f, 0f)); frames(1) }
        assertEquals("匀速走着", 0f, tilt(), 1f)
        frames(6)
        assertTrue("急停往前荡 ${tilt()}", tilt() < -5f)
        frames(300)
        assertEquals(0f, tilt(), 0.1f)
        assertEquals("累了", PidaiBeat.DANGLE, motion.stance)
        motion.release()
    }

    @Test
    fun `身子还抻着时换个地方抓，画面不跳`() {
        val motion = PidaiMotion()
        val scope = CoroutineScope(Dispatchers.Unconfined + clock)
        val first = scope.launch { motion.grab(0.2f) }
        frames(1)
        repeat(8) { motion.drag(Offset(0f, 14f)); frames(1) }
        fun shift() = Layer(Size(100f, 100f)).also { with(motion) { it.pose(1f, 100f) } }.translationY
        val before = shift()
        first.cancel()
        scope.launch { motion.grab(0.8f) }
        assertEquals(before, shift(), 0.01f)
        frames(1)
        assertEquals(before, shift(), 3f)
        motion.release()
    }

    private class Layer(override val size: Size) : GraphicsLayerScope by GraphicsLayerScope()
}
