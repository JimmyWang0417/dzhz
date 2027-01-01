package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.media.ExportedFileHistory
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.NotificationPage
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FiveCollectionContractsTest {
    @Test
    fun importedCoursesKeepSameCodeInDifferentSlotsAndReplaceTheTermInOrder() {
        val cache = TimelineCache()
        val monday = CourseItem(courseCode = "MOCK-1", courseName = "模拟课", weekBits = "11", dayOfWeek = 1)
        val tuesday = monday.copy(dayOfWeek = 2)
        val otherTerm = monday.copy(courseName = "其他学期")
        val previous = "2025-2026-2"
        val current = "2026-2027-1"
        ScheduleCache.storeFreshCourses(cache, previous, listOf(otherTerm), emptyMap())
        ScheduleCache.storeFreshCourses(cache, current, listOf(tuesday, monday), emptyMap())
        assertEquals(listOf(tuesday, monday), ScheduleCache.readRawCourses(cache, current))
        assertEquals(listOf(tuesday, monday), ScheduleCache.readOptimizedCourses(cache, current))

        ScheduleCache.storeFreshCourses(cache, current, listOf(monday), emptyMap())
        assertEquals(listOf(monday), ScheduleCache.readRawCourses(cache, current))
        assertEquals(listOf(monday), ScheduleCache.readOptimizedCourses(cache, current))
        assertEquals(listOf(otherTerm), ScheduleCache.readRawCourses(cache, previous))
    }

    @Test
    fun examsPreserveSameCourseMultipleSittingsAndDistinguishEmptyFromExpired() {
        val cache = TimelineCache()
        val term = "2026-2027-1"
        val first = ExamItem(courseCode = "MOCK-1", examDate = "2027-01-10", location = "模拟考场一")
        val second = first.copy(examDate = "2027-01-11", location = "模拟考场二")
        assertNull(ScheduleCache.readExams(cache, term))
        ScheduleCache.writeExams(cache, term, listOf(second, first))
        assertEquals(listOf(second, first), ScheduleCache.readExams(cache, term))
        ScheduleCache.writeExams(cache, term, emptyList())
        assertEquals(emptyList(), ScheduleCache.readExams(cache, term, ttlMs = 5))
        cache.now += 6
        assertNull(ScheduleCache.readExams(cache, term, ttlMs = 5))
        assertNull(ScheduleCache.readExams(cache, term))
    }

    @Test
    fun noticeRefreshKeepsEveryLinkFromALargePageAndTracksUnpushedNotices() {
        val store = keyValueStore("test-five-notice-${System.nanoTime()}")
        try {
            val state = NoticeWatchState(store)
            val source = NotificationSource.JWC
            val today = LocalDate(2026, 12, 19)
            state.configure(setOf(source), "关键词", false)
            fun pollRange(range: IntRange) = checkNotNull(state.pollPages(setOf(source), today) {
                NotificationPage(range.map { number ->
                    Notification("标题 $number", "https://example.invalid/$number", source, date = today)
                }, false)
            })
            state.commit(pollRange(0..349))
            assertEquals(350, state.seenLinks().size)
            val next = pollRange(1..350)
            assertEquals(listOf("https://example.invalid/350"), next.fresh.map { it.link })
            assertTrue(next.toPush.isEmpty())
            state.commit(next)
            assertTrue(pollRange(1..350).fresh.isEmpty())
            assertEquals(350, NoticeWatchState(store).seenLinks().size)
        } finally {
            store.clear()
        }
    }

    @Test
    fun sameMillisecondOrdersNewestRegistrationFirstAndClockRollbackStillReplacesUri() = runTest {
        val store = keyValueStore("test-five-history-${System.nanoTime()}")
        try {
            val history = ExportedFileHistory("fixture", store) {}
            val first = DownloadedFile("模拟甲.pdf", "application/pdf", "file://docs/a.pdf", 10L)
            val second = first.copy(name = "模拟乙.pdf", uri = "file://docs/b.pdf")
            history.record(first)
            history.record(second)
            assertEquals(listOf(second, first), history.records())
            val sameTime = first.copy(name = "新名称.pdf")
            history.record(sameTime)
            assertEquals(listOf(sameTime, second), history.records())
            val olderTime = sameTime.copy(savedAt = 9L)
            history.record(olderTime)
            assertEquals(listOf(second, olderTime), ExportedFileHistory("fixture", store) {}.records())
            history.deleteAll(listOf(second, second))
            assertEquals(listOf(olderTime), history.records())
        } finally {
            ExportedFileHistory.clear(store)
        }
    }

    private class TimelineCache : ScheduleCacheStore {
        private val entries = mutableMapOf<String, Pair<Long, String>>()
        var now = 100L

        override fun writeJson(key: String, json: String) {
            entries[key] = now to json
        }

        override fun readJson(key: String, ttlMs: Long): String? {
            val (stamp, json) = entries[key] ?: return null
            if (now - stamp <= ttlMs) return json
            dropJson(key)
            return null
        }

        override fun readJsonStale(key: String): String? = entries[key]?.second
        override fun dropJson(key: String) { entries.remove(key) }
        override fun ageMsOfJson(key: String): Long? = entries[key]?.let { now - it.first }
    }
}
