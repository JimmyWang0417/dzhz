package com.xjtu.toolbox.widget

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamItem
import kotlinx.datetime.*
import kotlin.test.*

class ScheduleCardsTest {
    private val monday = LocalDate(2026, 12, 28)
    private val now = LocalDateTime(monday, LocalTime(7, 30))
    private val c = CourseItem(courseName = "A", weekBits = "11", dayOfWeek = 1, startSection = 1, endSection = 2)
    private val term = ScheduleCards.TermSchedule(now, { 42 }, listOf(c), monday, emptyMap(), totalWeeks = 2)

    @Test fun calendarOverlayFollowsTheSelectedDayWithoutChangingTheTwoDayWindow() {
        val zone = TimeZone.of("Asia/Shanghai")
        val event = com.xjtu.toolbox.schedule.SystemCalendarEvent(
            title = "预约", begin = LocalDateTime(2026, 12, 29, 9, 0).toInstant(zone),
            end = LocalDateTime(2026, 12, 29, 10, 0).toInstant(zone), allDay = false,
        )
        val small = ScheduleCards.selectedDay(term, now, 0, 2) { from, days ->
            assertEquals(monday, from)
            assertEquals(ScheduleCards.LOOKAHEAD_DAYS.toInt() + 3, days)
            listOf(event)
        }
        assertTrue(small.courses.single().isCalendar)
        val large = ScheduleCards.twoDayData(monday, term.copy(calendar = listOf(event)))
        assertFalse(large.today.any { it.isCalendar })
        assertEquals(small.courses, large.tomorrow)
        assertTrue(ScheduleCards.twoDayData(monday, term).tomorrow.isEmpty())
    }

    @Test fun firstTapAfterMidnightMovesFromTodayWithoutReadingYesterdaySelection() {
        val date = monday.toEpochDays().toLong()
        for (saved in listOf(null, date - 1, date + 1)) {
            assertEquals(1 to 0, ScheduleCards.browse(monday, saved, 0) { fail() })
            assertEquals(7 to -1, ScheduleCards.browse(monday, saved, -1) { fail() })
            assertEquals(2 to 0, ScheduleCards.browse(monday, saved, 1) { fail() })
        }
    }

    @Test fun todaySelectionIsClampedBeforeCrossingWeeks() {
        val date = monday.toEpochDays().toLong()
        assertEquals(1 to 3, ScheduleCards.browse(monday, date, 1) { 7 to 2 })
        assertEquals(7 to 29, ScheduleCards.browse(monday, date, -1) { Int.MIN_VALUE to Int.MAX_VALUE })
        assertEquals(1 to -29, ScheduleCards.browse(monday, date, 1) { Int.MAX_VALUE to Int.MIN_VALUE })
        assertEquals(1 to 0, ScheduleCards.browse(monday, date, 0) { it to 0 })
    }

    @Test fun smallSelectionNeverMovesTwoDayCard() {
        assertEquals(1 to 1, ScheduleCards.shift(7, 0, 1))
        assertEquals(7 to -1, ScheduleCards.shift(1, 0, -1))
        assertEquals(1 to 30, ScheduleCards.shift(7, 30, 1))
        val small = ScheduleCards.selectedDay(term, now, 1, 2)
        assertEquals("第2周", small.weekText)
        assertEquals("周二", small.dayText)
        assertTrue(small.courses.isEmpty())
        val large = ScheduleCards.twoDayData(monday, term)
        assertEquals("A", large.today.single().name)
        assertTrue(large.tomorrow.isEmpty())
        assertEquals(42, large.today.single().color)
    }

    @Test fun sizesUseOriginalExamLabelAndFullTimeRange() {
        val row = WidgetCourse("A", "", 480, 550, 42, isExam = true)
        assertEquals("[考试] A · 考场待定" to "08:00-09:10", row.labels(true))
        assertEquals("[考试] A" to "08:00-09:10 考场待定", row.labels(false))
    }

    @Test fun holidayPreservesCustomCourse() {
        val holiday = term.copy(holidays = mapOf(monday to "放假"),
            all = listOf(c, c.copy(courseCode = "custom_1", courseName = "B")))
        assertEquals("B", ScheduleCards.twoDayData(monday, holiday).today.single().name)
        assertEquals("B", ScheduleCards.selectedDay(holiday, now, 0, 1).courses.single().name)
    }

    @Test fun examBeyondTeachingWeeksAndHiddenLocation() {
        val exam = ExamItem(courseName = "E", examDate = "2027-01-11", examTime = "10:00-12:00", location = "room")
        val date = LocalDateTime(2027, 1, 11, 8, 0)
        val result = ScheduleCards.selectedDay(term.copy(exams = listOf(exam), clock = date), date, 0, 1)
        assertEquals("第3周", result.weekText)
        assertTrue(result.courses.single().isExam)
        assertEquals(ScheduleCards.EXAM_PLACE_HIDDEN, result.courses.single().location)
    }

    @Test fun examLocationOptInIsReversibleAcrossBothSizes() {
        val exam = ExamItem(courseName = "E", examDate = monday.toString(), examTime = "10:00-12:00", location = "room")
        val store = com.xjtu.toolbox.platform.keyValueStore(ScheduleCards.PREFERENCES)
        store.remove(ScheduleCards.SHOW_EXAM_PLACE)
        try {
            assertFalse(ScheduleCards.showExamPlace())
            for (show in listOf(true, false)) {
                ScheduleCards.setShowExamPlace(show)
                val data = term.copy(all = emptyList(), exams = listOf(exam), showExamPlace = ScheduleCards.showExamPlace())
                val small = ScheduleCards.selectedDay(data, now, 0, 1).courses.single().location
                val large = ScheduleCards.twoDayData(monday, data).today.single().location
                assertEquals(show, "room" in small)
                assertEquals(small, large)
            }
        } finally {
            store.remove(ScheduleCards.SHOW_EXAM_PLACE)
        }
    }

    @Test fun noCacheAndRolloverAreDistinctFromEmptyDay() {
        assertEquals("还没有课表", ScheduleCards.twoDayData(monday, null).todayEmpty.title)
        assertEquals("假期中", ScheduleCards.selectedDay(term, LocalDateTime(2027, 1, 18, 9, 0), 0, 1).weekText)
        assertEquals(LocalDate(2026, 12, 29).atStartOfDayIn(TimeZone.of("Asia/Shanghai")).toEpochMilliseconds(),
            ScheduleCards.nextRefreshAt(now, emptyList()))
    }
}
