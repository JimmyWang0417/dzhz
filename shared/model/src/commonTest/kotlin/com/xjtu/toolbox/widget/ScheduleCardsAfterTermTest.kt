package com.xjtu.toolbox.widget

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** 学期过完了，2x2 课表小组件从「假期中」往前翻。 */
class ScheduleCardsAfterTermTest {
    private val term = ScheduleCards.TermSchedule(
        clock = LocalDateTime(2027, 2, 3, 9, 0), colors = { 0 }, all = emptyList(),
        startDate = LocalDate(2026, 9, 7), holidays = emptyMap(), totalWeeks = 16,
    )

    private fun page(offset: Int) = ScheduleCards.selectedDay(term, term.clock, offset, 1)

    @Test fun firstStepBackIsTheLastWeek() {
        assertEquals("假期中", page(0).empty.title)
        assertTrue("16" in page(-1).weekText, page(-1).weekText)
        assertTrue("15" in page(-2).weekText, page(-2).weekText)
    }
}
