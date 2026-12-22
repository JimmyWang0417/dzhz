package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

class SystemCalendarNoteTest {
    private val monday = LocalDate(2026, 3, 2)
    private val start = monday.atStartOfDayIn(CampusTimeZone)

    private fun event(begin: Int, end: Int, title: String = "讨论", place: String = "", allDay: Boolean = false) =
        SystemCalendarEvent(title, start + begin.minutes, start + end.minutes, allDay, place,
            calendarName = "private-calendar", eventId = 123456L)

    @Test fun daySlicesKeepTheCampusClockAndOnlyDisplayFields() {
        val events = listOf(
            event(-30, 0), event(0, 1440, "假日", allDay = true),
            event(540, 540, "提醒", "  "), event(845, 925, place = "教室"), event(1440, 1470),
        )
        assertEquals(
            "系统日历：\n假日｜2026-03-02 全天\n提醒｜2026-03-02 09:00\n讨论｜2026-03-02 14:05–15:25｜教室",
            systemCalendarNote(monday, 1, monday, events, emptyList()),
        )
    }

    @Test fun weekClipsOvernightEventsAndKeepsTheEndExclusive() {
        val events = listOf(event(1410, 2 * 1440 + 30), event(7 * 1440, 7 * 1440 + 60))
        assertEquals(
            "系统日历：\n讨论｜2026-03-02 23:30–24:00\n讨论｜2026-03-03 全天\n讨论｜2026-03-04 00:00–00:30",
            systemCalendarNote(monday, 7, monday, events, emptyList()),
        )
    }

    @Test fun savedEventsMatchByTermWeekDayTitleAndStartMinute() {
        val saved = CustomCourse(
            courseName = "讨论", weekBits = "10", dayOfWeek = 1, startSection = 1, endSection = 2,
            startMinuteOfDay = 540, termCode = "test",
        )
        val events = listOf(event(540, 600))
        assertEquals("", systemCalendarNote(monday, 1, monday, events, listOf(saved)))
        assertEquals("", systemCalendarNote(monday, 1, monday, emptyList(), emptyList()))
        for (other in listOf(saved.copy(weekBits = "01"), saved.copy(dayOfWeek = 2),
            saved.copy(courseName = "实验"), saved.copy(startMinuteOfDay = 541))) {
            assertEquals("系统日历：\n讨论｜2026-03-02 09:00–10:00",
                systemCalendarNote(monday, 1, monday, events, listOf(other)))
        }
        assertEquals("系统日历：\n讨论｜2026-03-02 全天",
            systemCalendarNote(monday, 1, monday, listOf(event(0, 1440, allDay = true)),
                listOf(saved.copy(startMinuteOfDay = 0))))
    }
}
