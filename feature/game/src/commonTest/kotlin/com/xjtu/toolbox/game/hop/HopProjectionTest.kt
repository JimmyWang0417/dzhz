package com.xjtu.toolbox.game.hop

import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HopProjectionTest {
    private fun afterFirstJump(seed: Int, score: Int): HopGame {
        val game = HopGame(Random(seed))
        game.score = score
        val first = game.aimTarget
        game.press(1)
        game.update(hypot(first.x, first.z) / JUMP_SPEED)
        game.release()
        game.update(FLIGHT_TIME)
        assertTrue(game.current === first)
        return game
    }

    // 原镜头在竖屏最窄，横向恰好容纳 5 个世界单位。只检查可落脚台面。
    private fun assertVisible(pad: Pad, camera: Iso, context: String) {
        val edge = pad.half * if (pad.round) sqrt(0.5f) else 1f
        val left = camera.p(pad.x - edge, pad.z + edge, 0f).x
        val right = camera.p(pad.x + edge, pad.z - edge, 0f).x
        assertTrue(left >= -0.00001f && right <= 5.00001f, "$context: [$left, $right]")
    }

    private fun camera(x: Float, z: Float) = Iso(2.5f - (x - z) * COS30, 0f, 1f)

    private fun HopGame.distanceTo(pad: Pad) = hypot(pad.baseX - current.x, pad.baseZ - current.z)

    @Test
    fun generatedPadsFitTheFixedViewAndRemainReachable() {
        for (score in listOf(0, 6, 60, 120)) {
            var forks = 0
            for (seed in 0..255) {
                val game = afterFirstJump(seed, score)
                val context = "score=$score seed=$seed"
                val iso = camera(game.focusX, game.focusZ)
                assertVisible(game.current, iso, context)
                if (game.targets.size == 2) {
                    forks++
                    assertEquals(setOf(0, 1), game.targets.map { it.axis }.toSet())
                    assertEquals(1, game.targets.count { it.bonus == FORK_BONUS })
                }
                for (pad in game.targets) {
                    assertVisible(pad, iso, context)
                    val distance = game.distanceTo(pad)
                    assertTrue(distance >= game.current.half + pad.half + 0.25f - 0.00001f, context)
                    assertTrue(distance + game.current.half <= JUMP_SPEED * MAX_CHARGE + 0.00001f, context)
                }
            }
            if (score == 120) assertEquals(72, forks)
        }
    }

    @Test
    fun alreadyVisibleForkDistancesStayUnchanged() {
        // 原生成器在这两组种子下的距离。第一组两边均可见，第二组仅左边越界。
        val both = afterFirstJump(seed = 2, score = 120)
        assertEquals(2.8269806f, both.distanceTo(both.targets.single { it.axis == 0 }), 0.00001f)
        assertEquals(1.5376587f, both.distanceTo(both.targets.single { it.axis == 1 }), 0.00001f)
        val one = afterFirstJump(seed = 18, score = 120)
        assertEquals(1.5713599f, one.distanceTo(one.targets.single { it.axis == 0 }), 0.00001f)
    }

    @Test
    fun movingPadsStayVisibleThroughAFullCycleWithCameraLag() {
        val axes = mutableSetOf<Int>()
        for (seed in 0..255) {
            val game = afterFirstJump(seed, 120)
            val pad = game.targets.singleOrNull()?.takeIf { it.moving } ?: continue
            axes += pad.axis
            var x = game.focusX
            var z = game.focusZ
            val dt = 1f / 60
            // 与 HopScreen 的平移一致。四秒覆盖完整往返，镜头不会瞬间跟到台面中心。
            repeat(240) { frame ->
                game.update(dt)
                x += (game.focusX - x) * (dt * 5f)
                z += (game.focusZ - z) * (dt * 5f)
                val iso = camera(x, z)
                val context = "seed=$seed frame=$frame"
                assertVisible(game.current, iso, context)
                assertVisible(pad, iso, context)
            }
        }
        assertEquals(setOf(0, 1), axes)
    }
}
