package com.xjtu.toolbox.agent.bot

import org.junit.Assert.assertTrue
import org.junit.Test

/** 经典小岱的踱步、挣扎、探头：换哪个形状，眼睛都要留在身体里，身体也不能跑出画布。 */
class MotionStateTest {
    private val states = listOf(STATE_WALK, STATE_STRUGGLE, STATE_PEEK)

    @Test
    fun `每种形状下眼睛都不溢出身体`() {
        for (shape in BOT_SHAPES) for (state in states) {
            val margin = eyeFitMargin(shape.radii, state.id)!!
            val rest = eyeFitMargin(shape.radii, STATE_POKE.id)!!
            assertTrue("${shape.id}/${state.id} 余量 $margin，戳是 $rest", margin > minOf(0.0, rest))
        }
    }

    @Test
    fun `身体留在画布内`() {
        for (state in states) for (i in 0..240) {
            val sil = state.pose(i / 30.0).sil
            val top = -sil.sy + sil.cy
            assertTrue("${state.id} @${i / 30.0} 顶到 $top", top > -1.22)
        }
    }
}
