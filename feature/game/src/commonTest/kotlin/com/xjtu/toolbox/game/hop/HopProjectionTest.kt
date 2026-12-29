package com.xjtu.toolbox.game.hop

import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HopProjectionTest {
    private val phone = Size(360f, 800f)

    private fun assertVisible(pad: Pad, iso: Iso, size: Size, description: String) {
        // 方台最外侧是对角顶点，圆台最外侧是与该对角线同向的圆周点。
        val edge = pad.half * if (pad.round) sqrt(0.5f) else 1f
        val left = iso.p(pad.x - edge, pad.z + edge, 0f).x
        val right = iso.p(pad.x + edge, pad.z - edge, 0f).x
        assertTrue(left > 0f && right < size.width, "$description: [$left, $right] outside $size")
    }

    @Test
    fun generatedForksFitEvenAtMaximumDifficulty() {
        var forks = 0
        for (seed in 0..255) {
            val game = HopGame(Random(seed))
            game.score = 120
            val first = game.aimTarget
            game.press(1)
            game.update(hypot(first.x, first.z) / JUMP_SPEED)
            game.release()
            game.update(FLIGHT_TIME)
            if (game.targets.size < 2) continue
            forks++
            for (size in listOf(phone, Size(320f, 480f), Size(800f, 360f))) {
                val iso = game.projection(size, game.focusX, game.focusZ)
                assertVisible(game.current, iso, size, "seed=$seed")
                for (pad in game.targets) assertVisible(pad, iso, size, "seed=$seed")
            }
        }
        assertTrue(forks > 0)
    }

    @Test
    fun movingPadRemainsVisibleWhileCameraCatchesUp() {
        val game = HopGame(Random(1))
        for (axis in 0..1) {
            val moving = Pad(if (axis == 0) 3.05f else 0f, if (axis == 1) 3.05f else 0f, 0.39f, false, PadKind.MOVING, axis, 0)
            game.targets = listOf(moving)
            val iso = game.projection(phone, camX = -1f, camZ = -1f)
            // 不依赖镜头追上移动台，两端极限位置都要可见。
            for (side in listOf(-1, 1)) {
                moving.phase = side * PI.toFloat() / 2
                assertVisible(moving, iso, phone, "axis=$axis side=$side")
                assertVisible(game.current, iso, phone, "axis=$axis")
            }
        }
    }

    @Test
    fun ordinaryLandingRetainsOriginalFraming() {
        val game = HopGame(Random(1))
        game.targets = listOf(Pad(2f, 0f, 0.5f, false, PadKind.NORMAL, 0, 0))
        for (size in listOf(phone, Size(800f, 360f))) {
            val iso = game.projection(size, game.focusX, game.focusZ)
            assertEquals(minOf(size.width, size.height * 0.6f) / 5f, iso.scale)
            val focus = iso.p(game.focusX, game.focusZ, 0f)
            assertEquals(size.width / 2, focus.x, 0.001f)
            assertEquals(size.height * 0.62f, focus.y, 0.001f)
        }
    }
}
