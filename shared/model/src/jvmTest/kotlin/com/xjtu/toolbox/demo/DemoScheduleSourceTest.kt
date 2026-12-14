package com.xjtu.toolbox.demo

import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.TermWeeks
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import com.xjtu.toolbox.schedule.ScheduleCapability
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class DemoScheduleSourceTest {
    private fun fixedClock(): Clock = object : Clock {
        override fun now() = Instant.parse("2026-12-06T16:01:00Z")
    }

    @Test
    fun startsAndExamsUseOneCampusDateAcrossMidnight() = runTest {
        var instant = Instant.parse("2026-12-06T16:01:00Z") // 北京时间周一
        val source = DemoScheduleSource(object : Clock { override fun now() = instant })
        instant = Instant.parse("2026-12-13T16:01:00Z")
        val current = source.currentTerm()
        val start = source.termStartDate(current)
        val today = LocalDate(2026, 12, 7)
        assertEquals(LocalDate(2026, 9, 14), start)
        assertEquals(13, TermWeeks.weekOf(start, today))
        val firstExam = source.examSchedule().first()
        assertEquals(LocalDate(2026, 12, 9), ExamCountdown.parseDate(firstExam.examDate))
        assertNotNull(ExamCountdown.startTimeOf(firstExam))
        val courseCodes = source.schedule().courses.map { it.courseCode }.toSet()
        assertTrue(source.examSchedule().all { it.courseCode in courseCodes })
        assertTrue(source.textbooks("").all { it.courseCode in courseCodes })
    }

    @Test
    fun eachTermHasItsOwnScheduleAndUnknownTermDoesNotFallBack() = runTest {
        val source = DemoScheduleSource(fixedClock())
        val (current, previous) = source.termList()
        assertEquals(current, source.currentTerm())
        assertEquals(listOf(current, previous), source.termNames().keys.toList())
        assertTrue(source.termStartDate(previous) < source.termStartDate(current))
        assertTrue(source.schedule(previous).courses.none { it in source.schedule(current).courses })
        assertTrue(source.schedule("unknown").courses.isEmpty())
        assertTrue(source.examSchedule("unknown").isEmpty())
    }

    @Test
    fun eachDemoHostSeedsItsOwnCacheAndNeedsNoCredentials() = runTest {
        val clock = fixedClock()
        val first = DemoScheduleHost(clock)
        val second = DemoScheduleHost(clock)
        val cache = first.cache(null)
        val term = first.session.ensureLogin().currentTerm()
        assertEquals(term, ScheduleCache.readCurrentTerm(cache))
        assertEquals(first.currentSchedule().courses, ScheduleCache.readCourses(cache, term, rememberCourseNames = false))
        cache.writeJson("sample-only", "{}")
        assertEquals(null, second.cache(null).readJsonStale("sample-only"))
        assertEquals(term, ScheduleCache.readCurrentTerm(second.cache(null)))
        assertFalse(first.login.hasCredentials)
        assertEquals(setOf(ScheduleCapability.CUSTOM_COURSE_EDIT, ScheduleCapability.ATTENDANCE, ScheduleCapability.LMS_LINK), first.honored)
        assertFalse(first.trackScheduleSource)
        assertTrue(first.customCourses.getAll(first.login.accountId).isEmpty())
    }
}
