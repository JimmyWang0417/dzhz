package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.Transaction
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 年度手账「那一刻」的几页：只说本机真记下的，说不准的宁可不说。 */
class YearMomentsTest {
    private fun tx(d: LocalDate, hm: String, where: String, amount: Double = -12.0) =
        Transaction(time = "$d $hm:00", merchant = where, amount = amount)

    private val spring = KnownTerm("2025-2026-2", "春季学期", "2026-02-23", "2026-07-05", 19)

    @Test
    fun lateNightPrefersTheLatestAndKnowsExamWeek() {
        val hours = mapOf(LocalDate(2026, 3, 10) to setOf(1), LocalDate(2026, 6, 28) to setOf(3, 14))
        val n = lateNight(hours, emptyList(), listOf(spring))!!
        assertEquals(LocalDate(2026, 6, 28), n.date)
        assertEquals("3 点多", n.clock)
        assertTrue(n.examWeek, "6.28 在春季学期最后两周")
        assertEquals(2, n.nights)
    }

    @Test
    fun aLateSwipeGivesMinutesAndPlace() {
        val d = LocalDate(2026, 5, 9)
        val n = lateNight(mapOf(d to setOf(3)), listOf(tx(d, "03:12", "东区超市")), emptyList())!!
        assertEquals("3:12", n.clock)
        assertEquals("东区超市", n.where)
        assertEquals(1, n.nights, "同一晚只算一个")
    }

    @Test
    fun noLateNightWhenNothingAfterMidnight() {
        val d = LocalDate(2026, 5, 9)
        assertNull(lateNight(mapOf(d to setOf(22, 23)), listOf(tx(d, "07:10", "康桥苑一楼")), emptyList()))
    }

    @Test
    fun newYearEveDinnerAtSchool() {
        val eve = LocalDate(2026, 2, 16)
        val stays = stayDays(2026, LocalDate(2026, 12, 26), listOf(tx(eve, "12:00", "梧桐苑一楼"), tx(eve, "18:12", "康桥苑一楼")))
        assertEquals(listOf("除夕"), stays.map { it.name })
        assertEquals("18:12，在康桥苑吃了年夜饭", stays.single().line)
    }

    @Test
    fun noStayWithoutASwipeThatDay() {
        assertTrue(stayDays(2026, LocalDate(2026, 12, 26), listOf(tx(LocalDate(2026, 2, 10), "12:00", "康桥苑"))).isEmpty())
    }

    @Test
    fun winterTripHasLastSwipeAndFirstMeal() {
        val txs = listOf(tx(LocalDate(2026, 1, 17), "07:40", "康桥苑一楼"), tx(LocalDate(2026, 2, 23), "12:05", "梧桐苑二楼"))
        val t = trips(listOf(LocalDate(2026, 1, 18) to 36), txs).single()
        assertEquals("寒假", t.label)
        assertEquals("7:40，在康桥苑", t.leave)
        assertEquals("12:05，在梧桐苑", t.back)
        assertTrue(t.backMeal)
    }

    @Test
    fun gapsOutsideHolidaysAreNotTrips() {
        val txs = listOf(tx(LocalDate(2026, 4, 1), "12:00", "康桥苑"), tx(LocalDate(2026, 4, 12), "12:00", "康桥苑"))
        assertTrue(trips(listOf(LocalDate(2026, 4, 2) to 10), txs).isEmpty(), "四月的空档多半是缺流水，不当离校")
    }

    @Test
    fun windowOnlyWhenMoreSpecificThanCanteen() {
        val d = LocalDate(2026, 3, 1)
        assertEquals("康桥苑二楼麻辣烫" to 9, topWindow(List(9) { tx(d, "12:00", "康桥苑二楼麻辣烫") }))
        assertNull(topWindow(List(9) { tx(d, "12:00", "康桥苑") }), "只有食堂名就没必要再说一遍")
        assertNull(topWindow(List(5) { tx(d, "12:00", "康桥苑二楼麻辣烫") }), "去得太少不算")
    }

    @Test
    fun rareMomentsPickOnceCanteenPriciestMealAndEarliestSwipe() {
        val txs = buildList {
            repeat(6) { i -> add(tx(LocalDate(2026, 3, i + 1), "12:00", "康桥苑一楼", -12.0)) }
            repeat(5) { i -> add(tx(LocalDate(2026, 4, i + 1), "12:00", "梧桐苑二楼", -14.0)) }
            add(tx(LocalDate(2026, 4, 18), "06:24", "康桥苑一楼", -6.0))
            add(tx(LocalDate(2026, 6, 21), "19:10", "南洋餐厅", -68.0))
            add(tx(LocalDate(2026, 10, 14), "12:18", "朗园餐厅", -15.0))
        }
        val moments = rareMoments(txs, emptyMap())
        assertEquals(listOf("最早的清晨", "最贵的一顿", "只去过一次"), moments.map { it.tag })
        assertTrue("朗园餐厅" in moments.last().line)
    }
}
