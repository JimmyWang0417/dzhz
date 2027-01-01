package com.xjtu.toolbox.agent

import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.TermAgenda
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProactiveSignalsMapperTest {

    private val now = LocalDateTime(2026, 4, 20, 9, 0)
    private val nowMs = 1_776_646_800_000L

    @Test fun localizedNoticeUsesSiteHostAndOnlyLibraryActionIdsCanBeConsumed() {
        val notice = InboxItem("notice:https://dean.xjtu.edu.cn/info/123.htm", InboxCategories.NOTICE,
            "Academic Affairs Office", "Exam")
        val unrelated = InboxItem("other:check_in", InboxCategories.LIBRARY, "Library", "Wrong source")
        fun snapshot(vararg todos: InboxItem) = ProactiveSignalsMapper.map(
            now, nowMs, null, emptyList(), null, null, null, null,
            InboxData(messages = listOf(notice), todos = mapOf(InboxCategories.LIBRARY to todos.toList())), emptySet(),
        )
        val ignored = snapshot(unrelated, unrelated.copy(id = "library:"))
        assertEquals(NotificationSource.JWC, ignored.signals.latestNoticeSource)
        assertNull(ignored.libraryId)
        assertNull(ignored.signals.libraryPendingAction)
        val valid = snapshot(unrelated, unrelated.copy(id = "library:check_in"))
        assertEquals("library:check_in", valid.libraryId)
        assertEquals("check_in", valid.signals.libraryPendingAction)
    }

    @Test
    fun mapsAllCachedSignalsAndFiltersConsumedReadAndStaleItems() {
        val noticeUrl = "https://dean.xjtu.edu.cn/info/123.htm"
        val inbox = InboxData(
            messages = listOf(
                InboxItem("grade:1", InboxCategories.GRADE, "Grade", "New grade", time = nowMs - 60_000L),
                InboxItem("grade:2", InboxCategories.GRADE, "Grade", "Already read", time = nowMs - 60_000L),
                InboxItem("grade:3", InboxCategories.GRADE, "Grade", "Already consumed", time = nowMs - 60_000L),
                InboxItem("grade:4", InboxCategories.GRADE, "Grade", "Stale", time = nowMs - 30 * 60 * 60 * 1000L),
                InboxItem(
                    id = "notice:$noticeUrl",
                    category = InboxCategories.NOTICE,
                    source = NotificationSource.JWC.displayName,
                    title = "Exam notice",
                    time = nowMs - 10_000L,
                    route = AppRoute.Browser(noticeUrl).id,
                ),
                InboxItem("att:1", InboxCategories.ATTENDANCE, "Attendance", "1 absence", time = nowMs - 5_000L),
            ),
            todos = mapOf(
                InboxCategories.COUPON to listOf(InboxItem("coupon:1", InboxCategories.COUPON, "Coupon", "Free meal coupon")),
                InboxCategories.LIBRARY to listOf(InboxItem("library:check_in", InboxCategories.LIBRARY, "Library", "Seat ready")),
            ),
            readAt = mapOf("grade:2" to nowMs - 1_000L),
        )
        val agenda = TermAgenda(
            termCode = "2025-2026-2",
            courses = listOf(
                CourseItem(
                    courseName = "Linear Algebra",
                    location = "A-203",
                    dayOfWeek = 1, // Monday 2026-04-20 (week 9)
                    startSection = 1,
                    endSection = 2,
                    weekBits = "000000001",
                ),
            ),
            start = LocalDate(2026, 2, 23),
            totalWeeks = 18,
        )
        val exams = listOf(
            ExamItem(
                courseName = "Calculus",
                examDate = "2026-04-20",
                examTime = "14:00-16:00",
                location = "B-101",
            ),
        )

        val snapshot = ProactiveSignalsMapper.map(
            now = now,
            nowMs = nowMs,
            agenda = agenda,
            exams = exams,
            balance = 42.5,
            nextCourseName = "Physics",
            minutesToClass = 15L,
            scheduleChange = "Room changed to C-102",
            inbox = inbox,
            consumedIds = setOf("grade:3"),
        )

        val s = snapshot.signals
        assertEquals(42.5, s.balance)
        assertEquals("Physics", s.nextCourseName)
        assertEquals(15L, s.minutesToClass)
        assertEquals(1, s.newGradeCount)
        assertEquals(setOf("grade:1"), snapshot.gradeIds)
        assertEquals("Exam notice", s.latestNotice)
        assertEquals(noticeUrl, s.latestNoticeLink)
        assertEquals(NotificationSource.JWC, s.latestNoticeSource)
        assertEquals("check_in", s.libraryPendingAction)
        assertEquals("Room changed to C-102", s.scheduleChange)
        assertEquals("1 absence", s.attendanceAlert)
        assertEquals("Free meal coupon", s.couponAlert)
        assertTrue(s.inClass)
        assertTrue(s.examToday)
        assertEquals("Calculus", s.examCountdown?.exam?.courseName)
    }

    @Test
    fun emptyCacheAndNegativeBalanceProduceCleanDefaults() {
        val snapshot = ProactiveSignalsMapper.map(
            now = now,
            nowMs = nowMs,
            agenda = null,
            exams = emptyList(),
            balance = -1.0,
            nextCourseName = null,
            minutesToClass = null,
            scheduleChange = null,
            inbox = InboxData(),
            consumedIds = emptySet(),
        )
        val s = snapshot.signals
        assertNull(s.balance)
        assertEquals(0, s.newGradeCount)
        assertNull(s.latestNotice)
        assertNull(s.libraryPendingAction)
        assertNull(s.examCountdown)
        assertNull(s.attendanceAlert)
        assertNull(s.couponAlert)
        assertFalse(s.inClass)
        assertFalse(s.examToday)
    }
}
