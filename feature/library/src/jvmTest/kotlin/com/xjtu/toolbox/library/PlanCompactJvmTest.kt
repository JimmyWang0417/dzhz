package com.xjtu.toolbox.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlanCompactJvmTest {

    private val unit = 10f

    @Test
    fun wideCorridorBetweenFurnitureShrinksToGap() {
        // 两块家具 [100,120] 与 [300,320]，中间 180 的空带压到 GAP 个座位宽
        val f = PlanCompact.axis(listOf(100f to 120f, 300f to 320f), emptyList(), 400f, unit)
        assertEquals(20f, f(120f) - f(100f), 0.01f, "家具本身不缩")
        assertEquals(PlanCompact.GAP * unit, f(300f) - f(120f), 0.01f)
        assertEquals(20f, f(320f) - f(300f), 0.01f)
    }

    @Test
    fun furnitureKeepsDistanceFromWall() {
        // 墙在 0 和 200；家具紧贴左墙（1）、离右墙 150
        val f = PlanCompact.axis(listOf(1f to 50f), listOf(0f, 200f), 200f, unit)
        assertEquals(PlanCompact.WALL_MIN * unit, f(1f) - f(0f), 0.01f, "贴墙的撑开")
        assertEquals(PlanCompact.WALL * unit, f(200f) - f(50f), 0.01f, "离墙太远的收窄")
    }

    @Test
    fun mappingIsMonotonic() {
        val f = PlanCompact.axis(listOf(10f to 30f, 200f to 260f, 700f to 720f), listOf(0f, 150f, 800f), 800f, unit)
        var last = f(0f)
        var x = 1f
        while (x <= 800f) {
            val y = f(x)
            assertTrue(y >= last - 1e-3f, "x=$x 处倒退")
            last = y
            x += 1f
        }
    }
}
