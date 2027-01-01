package com.xjtu.toolbox.card

import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MealHabitsTest {
    private val today = LocalDate(2026, 12, 28)
    private fun tx(ago: Int, clock: String, merchant: String = "梧桐苑餐厅", amount: Double = -10.0) =
        Transaction(time = "${today.minus(ago, DateTimeUnit.DAY)} $clock:00", merchant = merchant, amount = amount)

    private fun facts(vararg tx: Transaction) = mealFactsOf(mergeMealDays(emptyList(), tx.toList(), today), today, checkedAt = null)

    @Test
    fun `只看近三周，不含今天，洗澡算刷过卡不算吃饭`() {
        val facts = facts(
            tx(0, "07:30"), tx(1, "07:30"), tx(1, "09:10"), tx(2, "12:00"), tx(3, "08:00", merchant = "康桥浴室"),
            tx(21, "07:30"), tx(22, "07:30"), tx(4, "08:00", amount = 100.0),
        )
        assertEquals(4, facts.cardDays)
        assertEquals(2, facts.breakfastDays)
        assertTrue(facts.hadBreakfast)
        assertEquals(today, facts.lastUsed)
    }

    @Test
    fun `平时吃晚饭的时刻取中间那天，记录太少不算`() {
        assertNull(facts(tx(1, "18:00"), tx(2, "18:00"), tx(3, "18:00"), tx(4, "18:00")).usualDinner)
        val usual = facts(tx(1, "17:10"), tx(2, "18:00"), tx(2, "20:30"), tx(3, "18:20"), tx(4, "21:00"), tx(5, "17:40")).usualDinner
        assertEquals(18 * 60, usual)
    }

    @Test
    fun `今天和平时用同一个时段，五点前吃的、认不出的档口都算晚饭`() {
        assertTrue(facts(tx(0, "16:50")).hadDinner)
        assertTrue(facts(tx(0, "18:10", merchant = "某某科技")).hadDinner)
        assertEquals(false, facts(tx(0, "18:10", merchant = "康桥浴室")).hadDinner)
    }

    @Test
    fun `后取到的并进来，只有半天的不盖掉原来的`() {
        val saved = mergeMealDays(emptyList(), listOf(tx(1, "07:30"), tx(1, "18:00"), tx(21, "18:00")), today)
        val merged = mergeMealDays(saved, listOf(tx(1, "19:00"), tx(0, "07:40")), today)
        assertEquals(MealDay("2026-12-27", breakfast = true, dinner = 18 * 60), merged.single { it.day == "2026-12-27" })
        assertEquals(3, merged.size)
        assertEquals(2, mergeMealDays(merged, emptyList(), LocalDate(2026, 12, 29)).size, "过了三周的去掉")
    }

    private val noon = LocalDateTime(today, LocalTime(12, 0)).toInstant(CampusTimeZone).toEpochMilliseconds()
    private fun at(hour: Int, minute: Int = 0) = noon + ((hour - 12) * 60L + minute) * 60_000
    private val lunch = tx(0, "12:10", amount = -15.0)
    private val dinner = tx(0, "18:00", amount = -20.0)
    private val settled = MealLog().noted(100.0, listOf(lunch), at(13))

    @Test
    fun `余额先变、流水没到时不算新，到了才算`() {
        assertEquals(at(13), settled.checkedAt)
        val lagging = settled.noted(80.0, listOf(lunch), at(18, 1))
        assertNull(lagging.facts(emptyList(), today))
        assertNull(lagging.noted(80.0, null, at(18, 6)).facts(emptyList(), today), "余额没再变也不能当新的")
        val arrived = lagging.noted(80.0, listOf(dinner, lunch), at(18, 11))
        assertEquals(at(18, 11), arrived.checkedAt)
        assertTrue(arrived.facts(emptyList(), today)?.hadDinner == true)
    }

    @Test
    fun `隔了几笔才打开，只到了一部分不算齐`() {
        val night = tx(0, "19:00", amount = -5.0)
        val part = settled.noted(75.0, listOf(dinner, lunch), at(19, 1))
        assertEquals(0L, part.checkedAt)
        assertEquals(at(19, 6), part.noted(75.0, listOf(night, dinner, lunch), at(19, 6)).checkedAt)
    }

    /** 中午那笔等着没看，晚上又花了一笔：不能拿中午起的一小时来放行。 */
    @Test
    fun `等着的时候余额又变了，重新等`() {
        val snack = tx(0, "13:20", amount = -5.0)
        val waiting = settled.noted(95.0, listOf(lunch), at(13, 30))
        val evening = waiting.noted(75.0, listOf(snack, lunch), at(19, 6))
        assertNull(evening.facts(emptyList(), today))
        assertNull(evening.noted(75.0, listOf(snack, lunch), at(19, 11)).facts(emptyList(), today))
        val arrived = evening.noted(75.0, listOf(dinner, snack, lunch), at(19, 16))
        assertEquals(at(19, 16), arrived.checkedAt)
    }

    @Test
    fun `补传的流水时间更早也认得`() {
        val log = MealLog().noted(100.0, listOf(tx(0, "19:20", amount = -5.0)), at(19, 21))
        assertEquals(at(19, 30), log.noted(80.0, listOf(tx(0, "19:20", amount = -5.0), dinner), at(19, 30)).checkedAt)
    }

    @Test
    fun `只查余额没花钱就还是新的，一直对不上过一小时放行`() {
        assertEquals(at(14), settled.noted(100.0, null, at(14)).checkedAt)
        assertEquals(0L, MealLog().noted(100.0, null, at(14)).checkedAt, "从没取过流水")
        val odd = settled.noted(90.0, listOf(lunch), at(14))
        assertEquals(0L, odd.noted(90.0, listOf(lunch), at(14, 30)).checkedAt)
        val released = odd.noted(90.0, listOf(lunch), at(15))
        assertEquals(at(15), released.checkedAt)
        assertEquals(at(15, 5), released.noted(90.0, null, at(15, 5)).checkedAt)
    }

    @Test
    fun `换成更短的区间不丢早些日子的记录`() {
        val long = MealLog().noted(100.0, (1..15).flatMap { listOf(tx(it, "07:30"), tx(it, "18:00")) }, at(13))
        val short = long.noted(100.0, listOf(tx(1, "18:00")), at(14))
        assertEquals(15, short.facts(emptyList(), today)?.breakfastDays)
        assertEquals(at(14), short.checkedAt)
    }
}
