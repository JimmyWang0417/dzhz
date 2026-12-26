package com.xjtu.toolbox.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.xjtu.toolbox.weather.WeatherReading
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDateTime

class ChatterPoolTest {

    @Test
    fun linesFitBubbleWithoutEllipsis() {
        val long = ChatterPool.lines.filter { it.text.length > ChatterPool.MAX_CHARS }
        assertTrue("超字: ${long.map { it.id to it.text }}", long.isEmpty())
    }

    @Test
    fun idsAreUnique() {
        val dup = ChatterPool.lines.groupingBy { it.id }.eachCount().filter { it.value > 1 }
        assertTrue(dup.isEmpty())
    }

    @Test
    fun textsAreUnique() {
        val dup = ChatterPool.lines.groupingBy { it.text }.eachCount().filter { it.value > 1 }
        assertTrue("文案重复: $dup", dup.isEmpty())
    }

    @Test
    fun wrapAroundAndDisjointPeriodsMatch() {
        fun eligibleTexts(month: Int, hour: Int) =
            ChatterPool.eligible(LocalDateTime(2026, month, 15, hour, 0)).map { it.text }.toSet()

        // 跨午夜深夜时段：22, 23, 0..3
        for (h in 0..23) {
            assertEquals("hour $h", h in setOf(22, 23, 0, 1, 2, 3), "我不用睡觉，但你要" in eligibleTexts(5, h))
        }
        // 分段学期月份
        for (m in 1..12) {
            assertEquals("pick_fight month $m", m in setOf(2, 3, 8, 9), "选课像打仗" in eligibleTexts(m, 10))
            assertEquals("exam_qt month $m", m in setOf(6, 7, 12, 1), "考试月钱图爆了" in eligibleTexts(m, 10))
            assertEquals("app_coupon month $m", m in setOf(1, 2, 4, 5, 9, 10), "加餐券别忘领" in eligibleTexts(m, 10))
        }
        // 分段饭点时段
        for (h in 0..23) {
            assertEquals("app_pay hour $h", h in 7..13 || h in 17..19, "付款码就在这儿" in eligibleTexts(5, h))
        }
        assertFalse("选课像打仗" in eligibleTexts(1, 10))
    }

    @Test
    fun weatherChatterNeedsAReading() {
        val now = LocalDateTime(2026, 4, 15, 10, 0)
        fun weatherIds(reading: WeatherReading?) = ChatterPool.eligible(now, reading)
            .map { it.id }.filter { it.startsWith("wx_") || it == "me_rain" || it == "win_snow" }
        assertTrue(weatherIds(null).isEmpty())
        assertEquals(listOf("me_rain"), weatherIds(WeatherReading(0, 63, 20.0)))
        assertEquals(listOf("wx_nice"), weatherIds(WeatherReading(0, 0, 20.0)))
        assertEquals(listOf("win_snow"), weatherIds(WeatherReading(0, 71, 0.0)))
    }

    @Test
    fun everyHourHasLines() {
        val day = LocalDateTime(2026, 8, 23, 0, 0) // Sunday
        for (hour in 0..23) {
            val now = LocalDateTime(2026, 8, 23, hour, 0)
            val n = ChatterPool.eligible(now).size
            assertTrue("hour $hour only $n", n >= 3)
        }
    }

    @Test
    fun pickNeverTruncates() {
        val now = LocalDateTime(2026, 8, 23, 19, 30)
        val line = ChatterPool.pick(now, emptyList(), null, null)
        assertTrue(line != null && line.text.length <= ChatterPool.MAX_CHARS)
    }

    @Test
    fun legacyAliasSuppressesConsolidatedEntry() {
        val now = LocalDateTime(2026, 8, 23, 19, 30)
        val picked = (1..200).mapNotNull {
            ChatterPool.pick(now, listOf("pick_fight_b"), null, null, promos = false)?.id
        }
        assertTrue("picked should not be empty", picked.isNotEmpty())
        assertTrue("legacy alias pick_fight_b should suppress pick_fight", "pick_fight" !in picked)
    }
}
