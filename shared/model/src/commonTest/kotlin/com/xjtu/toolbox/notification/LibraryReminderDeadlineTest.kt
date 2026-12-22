package com.xjtu.toolbox.notification

import com.xjtu.toolbox.library.MyBookingInfo
import kotlin.test.*

class LibraryReminderDeadlineTest {
    private val seat = MyBookingInfo("A101", "东区", null, emptyMap())
    private val first = LibraryReminderPlan.Check(LibraryReminderPlan.CHECK_IN, 1, 15)
    private fun observe(previous: LibraryReminderDeadline?, generation: Int = 2, activation: Long = 44L) =
        LibraryReminderDeadline.observe(previous, first, generation, activation, 1000L, seat) { "fresh" }

    @Test fun refreshCannotPostponeTheDeadlineOrReopenACompletedSeries() {
        val original = observe(null)
        val refreshed = LibraryReminderDeadline.observe(original, first, 2, 44L, 900_000L, seat) { error("reset") }
        assertEquals(901_000L, refreshed.dueAt)
        assertFalse(refreshed.due(10, 900_999L))
        assertTrue(refreshed.due(10, 901_000L))
        val last = refreshed.advance(first.copy(attempt = 2, delayMinutes = 10), 920_000L, "second")
        assertEquals(refreshed.successorId, last.id)
        assertEquals(1_520_000L, last.dueAt)
        assertFalse(last.due(10, last.dueAt))
        assertTrue(last.due(11, last.dueAt))
        val complete = last.advance(null, last.dueAt, "done")
        assertFalse(complete.due(11, Long.MAX_VALUE))
        assertEquals(complete, observe(complete))
        assertEquals(original, observe(complete, generation = 3).copy(generation = 2))
        assertEquals(original, observe(complete, activation = 45L).copy(activatedAt = 44L))
    }

    @Test fun completedChecksAreScopedToTheSeatAreaAndCampusDay() {
        val done = observe(null).advance(null, 3000L, "done")
        fun refresh(booking: MyBookingInfo, time: Long = 10_000L) =
            LibraryReminderDeadline.observe(done, first, 2, 44L, time, booking) { "new" }
        assertEquals(done, refresh(seat.copy(seatId = " A101 ")))
        assertFalse(refresh(seat.copy(seatId = "B201")).complete)
        assertFalse(refresh(seat.copy(area = "西区")).complete)
        // At 16:00 UTC the campus day advances.
        assertFalse(refresh(seat, 16L * 3_600_000L).complete)
    }

    @Test fun returnAndCheckInNeverShareIdsAndDinnerDelayDoesNotRepeat() {
        val check = LibraryReminderPlan.Check(LibraryReminderPlan.RETURN, 1, 50)
        var item = LibraryReminderDeadline.observe(null, check, 3, 45L, 0L, seat) { "first" }
        assertEquals(3_000_000L, item.dueAt)
        for (attempt in 2..12) {
            val next = item.advance(check.copy(attempt = attempt, delayMinutes = 20), item.dueAt, "next")
            assertTrue(next.id in 12..13)
            assertEquals(item.successorId, next.id)
            assertEquals(1_200_000L, next.dueAt - item.dueAt)
            item = next
        }
        assertFailsWith<IllegalArgumentException> { item.advance(first, 0L, "bad") }
    }

    @Test fun boundedReadRetriesDoNotConsumeTheSecondCheckOrReuseTheRunningSlot() {
        var item = observe(null)
        for (failure in 1..5) {
            val next = item.retry(item.dueAt, "retry")
            assertEquals(item.successorId, next.id)
            assertEquals(failure * 10_000L, next.dueAt - item.dueAt)
            assertEquals(1, next.attempt)
            item = next
        }
        assertTrue(item.retry(item.dueAt, "stop").complete)
        val last = item.advance(first.copy(attempt = 2, delayMinutes = 10), item.dueAt, "next")
        assertEquals(item.successorId, last.id)
        assertEquals(0, last.failures)
    }
}
