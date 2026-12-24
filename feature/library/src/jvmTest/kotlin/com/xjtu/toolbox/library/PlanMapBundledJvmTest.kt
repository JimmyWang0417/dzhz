package com.xjtu.toolbox.library

import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.platform.readBundledText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlanMapBundledJvmTest {

    private fun seat(id: String, x: Float, y: Float, status: Int = PlanSeat.FREE) = PlanSeat(id, x, y, 20f, 20f, status)

    @Test
    fun planMapAreasMatchBundledJson() = runBlocking {
        val root = Json.parseToJsonElement(readBundledText("library-plans.json")) as JsonObject
        assertEquals(root.keys, PLAN_MAP_AREAS)
    }

    @Test
    fun everyBundledMapParses() = runBlocking {
        for (area in PLAN_MAP_AREAS) {
            val map = assertNotNull(loadPlanMap(area), "$area 解析失败")
            assertEquals(area, map.area)
            assertTrue(map.tables.isNotEmpty(), "$area 没有桌子")
            assertTrue(map.tables.all { it.outline().size >= 3 }, "$area 有画不出来的桌子")
            assertTrue((map.tables + map.objects).all { it.isValid }, "$area 有坐标不全的形状")
        }
    }

    @Test
    fun seatsAttachToNearestTableAndFaceAway() = runBlocking {
        // north2elian 的 A25..A27 在 (148,248) 那张竖桌左边
        val layout = SeatLayout(listOf(seat("A25", 115f, 210f), seat("A26", 115f, 238f), seat("A28", 160f, 266f)))
        val scene = assertNotNull(loadPlanScene("north2elian", layout, null))
        val t = assertNotNull(scene.tableOf["A25"])
        assertEquals(t, scene.tableOf["A28"])
        assertTrue(scene.backrest.getValue("A25").x < 0f, "左边的座位椅背朝左")
        assertTrue(scene.backrest.getValue("A28").x > 0f, "右边的座位椅背朝右")
        assertEquals("25", scene.shortIds["A25"])
    }

    @Test
    fun mismatchedImageFallsBack() = runBlocking {
        val layout = SeatLayout(listOf(seat("A25", 115f, 210f)))
        assertNull(loadPlanScene("no-such-area", layout, null))
        // 座位都跑到房间外面：学校改了布局，不能硬画
        assertNull(loadPlanScene("north2elian", SeatLayout(listOf(seat("A25", 5f, 5f), seat("A26", 6f, 740f))), null))
    }

    @Test
    fun wideContentRotatesOnPortraitViewport() = runBlocking {
        val layout = SeatLayout(listOf(seat("D001", 80f, 510f), seat("E006", 80f, 160f), seat("D168", 1140f, 650f)))
        val scene = assertNotNull(loadPlanScene("north2east", layout, null))
        assertEquals(0, scene.quarterTurnsFor(IntSize(800, 400)))
        // 入口在左：逆时针转，入口落到下方
        assertEquals(-1, scene.quarterTurnsFor(IntSize(400, 800)))
    }
}
