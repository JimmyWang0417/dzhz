package com.xjtu.toolbox.home

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.CUSTOM_COURSE_CODE_PREFIX
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleCache
import kotlinx.datetime.LocalDateTime
import kotlin.test.*

class HomeHintTest {
    private val now = LocalDateTime(2026, 9, 14, 10, 0)
    private fun course(minute: Int) = CourseItem(
        courseName = "自修", location = "主楼A-101", dayOfWeek = 1, weekBits = "1111111111111111",
        startSection = 0, endSection = 0, courseCode = CUSTOM_COURSE_CODE_PREFIX + minute,
        startMinuteOfDay = minute, endMinuteOfDay = minute + 30,
    )

    private fun focus(minute: Int, calendar: List<CourseItem> = emptyList()) =
        HomeHero.mobileSchedule(listOf(course(minute)), now.date, now.date, now = now, calendar = calendar)

    @Test fun bothHostsUseTheCurrentTermAndDoNotGuessMissingDates() {
        val term = ScheduleCache.TermSchedule("2026-2027-1", listOf(course(690)), now.date)
        fun read(value: ScheduleCache.TermSchedule?) =
            HomeHero.mobileFocus(value, emptyList(), emptyList(), emptySet(), now)
        assertEquals(focus(690), read(term))
        assertTrue(read(null).missing)
        assertTrue(read(term.copy(start = null)).missing)
        assertNull(read(term.copy(start = null)).next)
    }

    @Test fun gapUsesCourseTimeOnly() {
        assertNull(focus(689).freeGap)
        val gap = assertNotNull(focus(690).freeGap)
        assertTrue(gap.startsWith("空堂 90 分钟"))
        val meeting = focus(690, listOf(course(620).copy(courseName = "会议")))
        assertEquals(gap, meeting.freeGap)
        assertEquals("会议", meeting.next?.title)
    }

    @Test fun noGapDuringClassOrWithoutTerm() {
        assertNull(focus(590).freeGap)
        assertNull(HomeHero.mobileSchedule(listOf(course(700)), null, now.date, now = now).freeGap)
    }

    @Test fun holidayKeepsCustomButSkipsTeaching() {
        val regular = course(700).copy(courseCode = "math", startSection = 7, endSection = 8,
            startMinuteOfDay = -1, endMinuteOfDay = -1)
        fun hint(item: CourseItem) =
            HomeHero.mobileSchedule(listOf(item), now.date, now.date, setOf(now.date), now).freeGap
        assertNull(hint(regular))
        assertNotNull(hint(course(700)))
    }

    @Test fun mealWinsAndLoginTextIsUntouched() {
        val guest = HomeHero.mobilePlaceholder(false, false, false)
        assertSame(guest, withHomeHints(guest, "饭点", "空堂", true))
        val up = guest.copy(route = AppRoute.Schedule, detail = "原文")
        assertEquals("饭点 · 上课勿扰已开", withHomeHints(up, "饭点", "空堂", true)?.detail)
        assertEquals("空堂", withHomeHints(up, null, "空堂", false)?.detail)
        assertSame(up, withHomeHints(up, null, null, false))
    }
}
