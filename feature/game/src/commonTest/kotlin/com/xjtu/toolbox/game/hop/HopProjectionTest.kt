package com.xjtu.toolbox.game.hop

import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.abs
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
        val shadowRight = iso.p(pad.x + 0.08f + 1.05f * edge, pad.z - 0.22f - 1.05f * edge, 0f).x
        val handleRight = if (pad.round && pad.style == 2) {
            val center = iso.p(pad.x, pad.z, 0f).x
            center + (right - center) * 1.02f + 0.125f * iso.scale
        } else right
        val furthest = maxOf(right, shadowRight, handleRight)
        assertTrue(left > 0f && furthest < size.width, "$description: [$left, $furthest] outside $size")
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
                val iso = game.projection(size)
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
            val iso = game.projection(phone, Iso(180f, 496f, 72f), dt = 1f / 60)
            // 不依赖镜头追上移动台，两端极限位置都要可见。
            for (side in listOf(-1, 1)) {
                moving.phase = side * PI.toFloat() / 2
                assertVisible(moving, iso, phone, "axis=$axis side=$side")
                assertVisible(game.current, iso, phone, "axis=$axis")
            }
        }
    }

    @Test
    fun consecutiveJumpsKeepTheLandingPointContinuousAndAllTargetsVisible() {
        val dt = 1f / 60
        for (axis in 0..1) {
            fun pad(distance: Float, cup: Boolean = false) = Pad(
                if (axis == 0) distance else 0f, if (axis == 1) distance else 0f,
                0.5f, cup, PadKind.NORMAL, axis, if (cup) 2 else 0,
            )
            val game = HopGame(Random(1))
            game.targets = listOf(pad(2f))
            var iso = game.projection(phone)
            repeat(2) { jump ->
                val launch = game.current
                val landing = game.targets.single()
                val next = pad(4f + 2f * jump, cup = jump == 1)
                game.press(1)
                game.update(2f / JUMP_SPEED)
                game.release()
                repeat(160) { frame ->
                    val previous = iso
                    game.update(dt)
                    if (game.current === landing && game.targets.singleOrNull() !== next) game.targets = listOf(next)
                    iso = game.projection(phone, previous, dt)
                    val context = "axis=$axis jump=$jump frame=$frame"
                    // 除落脚点外也检查起跳点（第一跳是投影原点），防止用突然缩放抵消平移。
                    for (point in listOf(launch, landing)) {
                        val before = previous.p(point.x, point.z, 0f)
                        val after = iso.p(point.x, point.z, 0f)
                        val d = (after - before).getDistance()
                        assertTrue(d < 16f, "$context: $before → $after")
                    }
                    assertTrue(abs(iso.scale - previous.scale) < 4f, "$context: ${previous.scale} → ${iso.scale}")
                    assertTrue(iso.scale >= 0.70f * phone.width / 5f, "excessive zoom: $context")
                    assertVisible(game.current, iso, phone, context)
                    game.targets.forEach { assertVisible(it, iso, phone, context) }
                }
                assertTrue(game.current === landing)
                assertTrue(abs(iso.scale - game.projection(phone).scale) < 0.01f)
            }
        }
    }

    @Test
    fun ordinaryLandingRetainsOriginalFraming() {
        val game = HopGame(Random(1))
        game.targets = listOf(Pad(2f, 0f, 0.5f, false, PadKind.NORMAL, 0, 0))
        for (size in listOf(phone, Size(800f, 360f))) {
            val iso = game.projection(size)
            assertEquals(minOf(size.width, size.height * 0.6f) / 5f, iso.scale)
            val focus = iso.p(game.focusX, game.focusZ, 0f)
            assertEquals(size.width / 2, focus.x, 0.001f)
            assertEquals(size.height * 0.62f, focus.y, 0.001f)
        }
    }
}
