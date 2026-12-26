package com.xjtu.toolbox.home

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.TermAgenda
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 「日程」格子：没课、放假、上完、还有课、没有课表缓存，各说各的。 */
class ScheduleTodayTest {
    private val stat = HomeStat("1 门课", "2026-2027-1 学期")
    /** 周三第 1、2 节。 */
    private val course = CourseItem(
        courseName = "大学物理", teacher = "", location = "", weekBits = "1".repeat(20),
        dayOfWeek = 3, startSection = 1, endSection = 2, courseCode = "", courseType = "",
    )

    private fun agenda(
        courses: List<CourseItem> = listOf(course),
        holidays: Map<LocalDate, String> = emptyMap(),
        synced: Boolean = true,
    ) = TermAgenda("2026-2027-1", courses, LocalDate(2026, 8, 31), 20, holidays, synced)

    private fun lines(agenda: TermAgenda, day: Int, hour: Int) =
        HomeScheduleStats.withToday(stat, agenda, LocalDateTime(2026, 12, day, hour, 0))!!.lines.map { it.text }

    @Test fun dayWithoutCoursesSaysNoClass() {
        // 2026-12-26 周六凌晨
        assertEquals(listOf("今天没课"), lines(agenda(), day = 26, hour = 1))
        assertEquals(listOf("今天没课"), lines(agenda(emptyList()), day = 23, hour = 9))
    }

    @Test fun holidaySaysItsName() {
        val holidays = mapOf(LocalDate(2026, 12, 23) to "元旦")
        assertEquals(listOf("元旦"), lines(agenda(holidays = holidays), day = 23, hour = 7))
    }

    @Test fun finishedDaySaysDone() {
        assertEquals(listOf("今天的课都上完了"), lines(agenda(), day = 23, hour = 22))
    }

    @Test fun remainingCoursesAreListed() {
        assertEquals(listOf("08:00  大学物理"), lines(agenda(), day = 23, hour = 7))
    }

    @Test fun missingScheduleCacheNeverSaysNoClass() {
        val now = LocalDateTime(2026, 12, 26, 1, 0)
        assertNull(HomeScheduleStats.withToday(null, agenda(emptyList(), synced = false), now))
        assertEquals(stat, HomeScheduleStats.withToday(stat, agenda(emptyList(), synced = false), now))
    }

    @Test fun termProfileIsKeptAndDefaultsToToday() {
        val now = LocalDateTime(2026, 12, 26, 1, 0)
        assertEquals(stat, HomeScheduleStats.withToday(stat, agenda(), now)?.copy(lines = emptyList()))
        assertEquals("今天", HomeScheduleStats.withToday(null, agenda(emptyList()), now)?.value)
    }
}
