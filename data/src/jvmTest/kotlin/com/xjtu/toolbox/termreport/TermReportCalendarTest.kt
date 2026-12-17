package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.calendar.SchoolTerm
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TermReportCalendarTest {
    @Test
    fun lastTeachingWeekAndArchivedTermsFollowTheSameCalendarRules() = runTest {
        val store = keyValueStore("term-report-calendar-${UUID.randomUUID()}")
        try {
            var available = true
            val calendar = TermReportCalendar(store) {
                check(available)
                listOf(
                    SchoolTerm(
                        id = "autumn",
                        startDate = LocalDate(2026, 9, 7),
                        endDate = LocalDate(2027, 1, 3),
                        termName = "第一学期",
                        yearName = "2026-2027",
                        totalWeeks = 19,
                        workDays = 0,
                        events = emptyList(),
                    ),
                )
            }
            val current = calendar.status(LocalDate(2027, 1, 10), history = true)
            assertEquals("2026-2027-1", current.current?.first?.code)
            assertEquals(18, current.current?.second)
            assertEquals(listOf("2025-2026-2"), current.allEnded.map { it.code })
            available = false
            val later = calendar.status(LocalDate(2027, 2, 1), history = true)
            assertEquals("2026-2027-1", later.ended?.code)
            assertEquals(listOf("2026-2027-1", "2025-2026-2"), later.allEnded.map { it.code })
        } finally {
            store.clear()
        }
    }

    @Test
    fun cachedArchiveNeverFetchesAndCancelledRefreshDoesNotReplaceIt() = runTest {
        val store = keyValueStore("term-report-calendar-${UUID.randomUUID()}")
        try {
            var calls = 0
            val calendar = TermReportCalendar(store) {
                calls++
                throw CancellationException("leave")
            }
            val term = KnownTerm("2026-2027-2", "第二学期", "2027-02-15", "2027-06-27", 19)
            calendar.rememberResolved(term)
            assertEquals(term, calendar.cachedReportTerm(term.code))
            assertEquals(0, calls)
            assertFailsWith<CancellationException> { calendar.knownTerms() }
            assertEquals(term, calendar.cachedReportTerm(term.code))
            assertEquals(1, calls)
        } finally {
            store.clear()
        }
    }
}
