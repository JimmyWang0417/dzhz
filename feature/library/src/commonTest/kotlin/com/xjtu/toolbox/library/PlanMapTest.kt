package com.xjtu.toolbox.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanMapTest {

    @Test
    fun everyBundledMapParses() {
        for (area in PLAN_MAP_SOURCES.keys) {
            val map = assertNotNull(planMapOf(area), "$area 解析失败")
            assertEquals(area, map.area)
            assertTrue(map.tables.isNotEmpty(), "$area 没有桌子")
            assertTrue(map.tables.all { it.outline().size >= 3 }, "$area 有画不出来的桌子")
        }
    }

    private fun seat(id: String, x: Float, y: Float, status: Int = PlanSeat.FREE) = PlanSeat(id, x, y, 20f, 20f, status)

    @Test
    fun seatsAttachToNearestTableAndFaceAway() {
        // north2elian 的 A25..A27 在 (148,248) 那张竖桌左边
        val layout = SeatLayout(listOf(seat("A25", 115f, 210f), seat("A26", 115f, 238f), seat("A28", 160f, 266f)))
        val scene = assertNotNull(planSceneOf("north2elian", layout, null))
        val t = assertNotNull(scene.tableOf["A25"])
        assertEquals(t, scene.tableOf["A28"])
        assertTrue(scene.backrest.getValue("A25").x < 0f, "左边的座位椅背朝左")
        assertTrue(scene.backrest.getValue("A28").x > 0f, "右边的座位椅背朝右")
        assertEquals("25", scene.shortIds["A25"])
    }

    @Test
    fun mismatchedImageFallsBack() {
        val layout = SeatLayout(listOf(seat("A25", 115f, 210f)))
        assertNull(planSceneOf("no-such-area", layout, null))
        // 座位都跑到房间外面：学校改了布局，不能硬画
        assertNull(planSceneOf("north2elian", SeatLayout(listOf(seat("A25", 5f, 5f), seat("A26", 6f, 740f))), null))
    }

    @Test
    fun shortGeometryIsInvalid() {
        assertTrue(PlanShape(r = listOf(1f, 2f, 3f, 4f)).isValid)
        assertTrue(!PlanShape(r = listOf(1f, 2f, 3f)).isValid)
        assertTrue(!PlanShape(a = listOf(1f, 2f)).isValid)
        assertTrue(!PlanShape(p = listOf(0f, 0f, 1f, 1f)).isValid)
        assertTrue(!PlanShape(p = listOf(0f, 0f, 100f, 0f, 100f, 100f, 0f)).isValid)
        assertTrue(!PlanShape().isValid)
        for (area in PLAN_MAP_SOURCES.keys) {
            val map = assertNotNull(planMapOf(area))
            assertTrue((map.tables + map.objects).all { it.isValid }, "$area 有坐标不全的形状")
        }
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
    fun wideContentRotatesOnPortraitViewport() {
        val layout = SeatLayout(listOf(seat("D001", 80f, 510f), seat("E006", 80f, 160f), seat("D168", 1140f, 650f)))
        val scene = assertNotNull(planSceneOf("north2east", layout, null))
        assertEquals(0, scene.quarterTurnsFor(IntSize(800, 400)))
        // 入口在左：逆时针转，入口落到下方
        assertEquals(-1, scene.quarterTurnsFor(IntSize(400, 800)))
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
