package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.DemoScheduleSource
import com.xjtu.toolbox.error.AccountSwitchedFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class EnsureScheduleCacheTest {
    private val code = "fixture-term"
    private val cache = DemoScheduleHost().cache(null).also {
        ScheduleCache.writeStartDate(it, code, LocalDate(2026, 3, 2))
        ScheduleCache.writeRawCourses(it, code, emptyList())
    }
    private val calls = mutableListOf<String>()
    private var current = true
    private var onRead: (String) -> Unit = {}
    private val source = object : JwxtScheduleSource by DemoScheduleSource() {
        override suspend fun termList(): List<String> {
            calls += "terms"
            onRead("terms")
            return listOf(code)
        }

        override suspend fun examSchedule(term: String?): List<ExamItem> {
            calls += "exams"
            onRead("exams")
            return listOf(ExamItem("已撤销"))
        }

        override suspend fun textbooks(studentId: String, term: String?): List<TextbookItem> {
            calls += "books"
            onRead("books")
            return listOf(TextbookItem(textbookName = "旧教材"))
        }
    }

    private suspend fun fill() = ensureScheduleCache(
        cache, source, code, "fixture-student", { current },
        fetchCourses = { error("已有空课表不应重拉") }, holidays = { emptyMap() },
    )

    @Test fun homeDoesNotOverwriteSchedulePageRefreshEvenWhenAllExamsWereCancelled() = runTest {
        val fresh = listOf(TextbookItem(textbookName = "新教材"))
        onRead = { part ->
            when (part) {
                "exams" -> ScheduleCache.writeExams(cache, code, emptyList())
                "books" -> ScheduleCache.writeTextbooks(cache, code, fresh)
            }
        }
        fill()
        assertEquals(listOf("terms", "exams", "books"), calls)
        assertEquals(emptyList(), ScheduleCache.readExams(cache, code))
        assertEquals(fresh, ScheduleCache.readTextbooks(cache, code))
        val replacement = listOf(ExamItem("新考试"))
        ScheduleCache.writeExams(cache, code, replacement)
        ScheduleCache.writeTextbooks(cache, code, emptyList())
        assertEquals(replacement, ScheduleCache.readExams(cache, code))
        assertEquals(emptyList(), ScheduleCache.readTextbooks(cache, code))
    }

    /** 本机一份课表都没有，而调停课记录又没取到：用没调过课的原样，不能空着。 */
    @Test fun coursesWithoutChangeRecordsStillFillAnEmptyCache() = runTest {
        val plain = listOf(CourseItem(courseName = "没调过课的原样", weekBits = "1", dayOfWeek = 1, startSection = 1, endSection = 2))
        val empty = DemoScheduleHost().cache(null)
        ScheduleCache.writeStartDate(empty, code, LocalDate(2026, 3, 2))
        ensureScheduleCache(empty, source, code, null, { true }, { throw ScheduleChangesMissing(plain) }, { emptyMap() })
        assertEquals(plain, ScheduleCache.readRawCourses(empty, code, Long.MAX_VALUE))
    }

    /** 刚清过缓存就问某个历史学期：补它的课表，同时记下真正的本学期。 */
    @Test fun fillingANamedTermStillRecordsTheRealCurrentTerm() = runTest {
        val empty = DemoScheduleHost().cache(null)
        empty.dropJson("schedule_current_term")
        assertNull(ScheduleCache.readCurrentTerm(empty))
        ScheduleCache.writeStartDate(empty, "past-term", LocalDate(2025, 3, 3))
        ensureScheduleCache(empty, source, "past-term", null, { true }, { emptyList() }, { emptyMap() })
        assertEquals(emptyList(), ScheduleCache.readCourses(empty, "past-term"))
        assertEquals(source.currentTerm(), ScheduleCache.readCurrentTerm(empty))
    }

    @Test fun ordinaryExamFailureStillAllowsTextbooks() = runTest {
        onRead = { if (it == "exams") error("离线") }
        fill()
        assertNull(ScheduleCache.readExams(cache, code))
        assertEquals("旧教材", ScheduleCache.readTextbooks(cache, code)?.single()?.textbookName)
    }

    @Test fun cancellationAndAccountSwitchAbortFurtherReads() = runTest {
        val cancelled = CancellationException("cancelled")
        onRead = { if (it == "terms") throw cancelled }
        assertSame(cancelled, assertFailsWith<CancellationException> { fill() })
        assertEquals(listOf("terms"), calls)
        calls.clear()
        val switched = object : Exception(), AccountSwitchedFailure {}
        onRead = { if (it == "exams") throw switched }
        assertSame(switched, assertFailsWith<Exception> { fill() })
        assertEquals(listOf("terms", "exams"), calls)
        assertNull(ScheduleCache.readTextbooks(cache, code))
    }

    @Test fun lateExamResponseAfterAccountChangeIsDiscardedWithoutFetchingBooks() = runTest {
        onRead = { if (it == "exams") current = false }
        fill()
        assertEquals(listOf("terms", "exams"), calls)
        assertNull(ScheduleCache.readExams(cache, code))
        assertNull(ScheduleCache.readTextbooks(cache, code))
    }
}
