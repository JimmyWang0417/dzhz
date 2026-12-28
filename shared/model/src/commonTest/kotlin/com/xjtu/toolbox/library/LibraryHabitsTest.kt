package com.xjtu.toolbox.library

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LibraryHabitsTest {
    private val cards = listOf(
        LibraryCard("2026-12-07", "钱学森图书馆", "三楼A区", "032", "已完成"),
        LibraryCard("2026-12-07", "钱学森图书馆", "三楼A区", "033", "已完成"),
        LibraryCard("2026-12-14", "钱学森图书馆", "三楼A区", "032", "使用中"),
        LibraryCard("2026-12-15", "钱学森图书馆", "二楼B区", "010", "已违约"),
        LibraryCard("2026-12-16", "钱学森图书馆", "二楼B区", "010", "已取消"),
        LibraryCard("2026-12-20", "钱学森图书馆", "二楼B区", "011", "已预约"),
        LibraryCard("2026-12-21", "钱学森图书馆", "二楼B区", "013", ""),
        LibraryCard("日期没认出来", "", "二楼B区", "012", "已完成"),
    )

    @Test
    fun `取消、违约和状态不明的不算去过，同一天换座只算一天`() {
        val habits = LibraryHabits.of(cards)!!
        assertEquals(2, habits.days)
        assertEquals(7, habits.bookings)
        assertEquals(1, habits.missed)
        assertEquals(listOf("032" to 2, "033" to 1), habits.seats.map { it.seat to it.times })
        assertEquals(listOf("三楼A区" to 3), habits.areas)
        assertEquals(listOf(2, 0, 0, 0, 0, 0, 0), habits.weekdays)
    }

    @Test
    fun `只看一段时间，没有记录时是 null`() {
        assertEquals(1, LibraryHabits.of(cards, LocalDate(2026, 12, 10))!!.days)
        assertNull(LibraryHabits.of(cards, LocalDate(2027, 1, 1)))
        assertNull(LibraryHabits.of(emptyList()))
    }
}
