package com.xjtu.toolbox.notification

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*

class NoticeResultsTest {
    private val oa = NotificationSource.OA
    private val other = NotificationSource.SE
    private val first = Notification("Kotlin 课程通知", "same", oa, date = LocalDate(2026, 1, 1))
    private val second = first.copy(source = other, date = LocalDate(2026, 2, 1))

    @Test fun listPreservesBothSourcesWhileSearchKeepsFirstLink() {
        val list = NoticeResults.merge(listOf(
            oa to Result.success(NotificationPage(listOf(first), true)),
            other to Result.success(NotificationPage(listOf(second), false)),
        ))
        assertEquals(listOf(second, first), list.items)
        assertTrue(list.hasMore)
        val search = NoticeResults.search(listOf(
            oa to Result.success(listOf(first)), other to Result.success(listOf(second)),
        ))
        assertEquals(listOf(first), search.items)
        assertFalse(search.hasMore)
    }

    @Test fun skippedPagesDoNotSupplyRowsOrPagination() {
        val list = NoticeResults.merge(listOf(
            oa to Result.success(NotificationPage(listOf(first), true, failed = true)),
            other to Result.success(NotificationPage(emptyList(), true)),
        )) { it == other }
        assertEquals(setOf(oa, other), list.skipped)
        assertTrue(list.nothingFetched())
        assertFalse(list.hasMore)
    }

    @Test fun titleFallbackRequiresEveryWord() {
        assertEquals(listOf(first), NoticeResults.filterTitles(listOf(first), " 通知  KOTLIN "))
        assertTrue(NoticeResults.filterTitles(listOf(first), "通知 考试").isEmpty())
    }

    @Test fun oneDelayedRetryPerSource() = runTest {
        var attempts = 0
        var resets = 0
        val result = NoticeResults.searchSource({ resets++ }) {
            attempts++
            if (attempts == 1) error("offline")
            listOf(first)
        }
        assertEquals(listOf(first), result.getOrThrow())
        assertEquals(2, attempts)
        assertEquals(1, resets)
        assertEquals(1200L, testScheduler.currentTime)
    }

    @Test fun cancelledSearchNeverRetries() = runTest {
        var calls = 0
        assertFailsWith<CancellationException> {
            NoticeResults.searchSource { calls++; throw CancellationException() }
        }
        assertEquals(1, calls)
    }
}
