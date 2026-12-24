package com.xjtu.toolbox.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlanMapTest {

    @Test
    fun shortGeometryIsInvalid() {
        assertTrue(PlanShape(r = listOf(1f, 2f, 3f, 4f)).isValid)
        assertTrue(!PlanShape(r = listOf(1f, 2f, 3f)).isValid)
        assertTrue(!PlanShape(a = listOf(1f, 2f)).isValid)
        assertTrue(!PlanShape(p = listOf(0f, 0f, 1f, 1f)).isValid)
        assertTrue(!PlanShape(p = listOf(0f, 0f, 100f, 0f, 100f, 100f, 0f)).isValid)
        assertTrue(!PlanShape().isValid)
    }

    @Test
    fun turningKeepsZoomedView() {
        val t = PlanTransform()
        t.updateViewport(IntSize(400, 800))
        t.bind("a", 1366, 768, Rect(40f, 100f, 1300f, 700f), 0, clipToHome = true)
        t.zoomAround(t.homeScale * 3f, Offset(200f, 400f))
        val center = t.viewCenterInImage
        val scale = t.scale
        t.bind("a", 1366, 768, Rect(40f, 100f, 1300f, 700f), 1, clipToHome = true)
        assertEquals(1, t.quarterTurns)
        assertEquals(scale, t.scale)
        val after = t.viewCenterInImage
        assertTrue(abs(after.x - center.x) < 1f && abs(after.y - center.y) < 1f, "$center -> $after")
        // 换区域仍回到全览
        t.bind("b", 1366, 768, Rect(40f, 100f, 1300f, 700f), 1, clipToHome = true)
        assertTrue(!t.zoomedIn)
    }

    @Test
    fun rotatedTransformRoundTrips() {
        for (turns in listOf(1, -1)) {
            val t = PlanTransform()
            t.updateViewport(IntSize(400, 800))
            t.bind("a", 1366, 768, Rect(40f, 100f, 1300f, 700f), turns, clipToHome = true)
            assertTrue(t.ready)
            for (p in listOf(Offset(40f, 100f), Offset(700f, 400f), Offset(1300f, 700f))) {
                val back = t.toImage(t.toScreen(p))
                assertTrue(abs(back.x - p.x) < 0.01f && abs(back.y - p.y) < 0.01f, "turns=$turns $p -> $back")
            }
            // 竖屏视口装横长 home：转过之后按宽度铺满
            val tl = t.toScreen(Offset(40f, 100f))
            val br = t.toScreen(Offset(1300f, 700f))
            assertTrue(abs(abs(br.y - tl.y) - 800f) < 1f || abs(abs(br.x - tl.x) - 400f) < 1f)
        }
    }
}
