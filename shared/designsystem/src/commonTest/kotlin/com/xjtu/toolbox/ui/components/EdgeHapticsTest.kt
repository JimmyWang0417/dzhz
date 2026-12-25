package com.xjtu.toolbox.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

class EdgeHapticsTest {
    private var ticks = 0
    private val edge = EdgeHaptics { ticks++ }

    @Test fun pullingOutTicksOnRelease() {
        edge.pressed(true)
        edge.onOffset(12f); edge.onOffset(40f)
        assertEquals(0, ticks)
        edge.pressed(false)
        assertEquals(1, ticks)
        // 回弹途中经过 0 不再震
        edge.onOffset(5f); edge.onOffset(0f); edge.onOffset(-2f); edge.onOffset(0f)
        assertEquals(1, ticks)
    }

    @Test fun flingingIntoTheEdgeTicksOnce() {
        edge.pressed(true); edge.pressed(false)
        edge.onOffset(-6f); edge.onOffset(-20f); edge.onOffset(0f)
        assertEquals(1, ticks)
        // 没有新手势，程序自己滚到头不震
        edge.onOffset(-6f)
        assertEquals(1, ticks)
    }

    @Test fun ordinaryScrollingIsSilent() {
        repeat(3) { edge.pressed(true); edge.pressed(false) }
        assertEquals(0, ticks)
    }
}
