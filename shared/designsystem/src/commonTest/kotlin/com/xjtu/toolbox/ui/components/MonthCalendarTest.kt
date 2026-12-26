package com.xjtu.toolbox.ui.components

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth

class MonthCalendarTest {
    @Test
    fun weeksStartOnMondayAndCoverTheWholeMonth() {
        // 2026 年 2 月 1 日是周日：前面空六格
        val weeks = monthWeeks(YearMonth(2026, 2))
        assertEquals(6, weeks.size)
        assertEquals(List(6) { null } + LocalDate(2026, 2, 1), weeks.first())
        assertEquals((1..28).toList(), weeks.flatten().filterNotNull().map { it.day })
        // 31 天、从周日开始的月份要占满六行
        assertEquals(31, monthWeeks(YearMonth(2026, 3)).last().filterNotNull().last().day)
    }

    @Test
    fun keysMoveTheSelectedDay() {
        val friday = LocalDate(2026, 12, 25)
        fun move(key: Key, shift: Boolean = false) = calendarMove(key, shift)?.invoke(friday)?.toString()
        assertEquals("2026-12-24", move(Key.DirectionLeft))
        assertEquals("2027-01-01", move(Key.DirectionDown))
        assertEquals("2026-12-21", move(Key.MoveHome))
        assertEquals("2026-12-27", move(Key.MoveEnd))
        assertEquals("2027-01-25", move(Key.PageDown))
        assertEquals("2025-12-25", move(Key.PageUp, shift = true))
        assertNull(move(Key.A))
        // 月底翻到短的月份停在最后一天
        assertEquals(LocalDate(2027, 2, 28), calendarMove(Key.PageDown, false)!!(LocalDate(2027, 1, 31)))
    }
}
