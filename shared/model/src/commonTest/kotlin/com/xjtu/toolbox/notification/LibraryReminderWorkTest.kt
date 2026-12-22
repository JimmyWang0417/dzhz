package com.xjtu.toolbox.notification

import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

class LibraryReminderWorkTest {
    private val booking = MyBookingInfo("A101", "东区", "已预约", mapOf(LibraryReminderPlan.CHECK_IN to "private-url"))
    private val prefs = keyValueStore("fixture_library_reminder_work")
    private var now = 1000L
    private var revision = 0
    private val work = LibraryReminderWork(prefs, { now }) { (++revision).toString() }

    private fun start(): Int {
        prefs.clear()
        val first = assertNotNull(work.observe(booking, null, 2, 44L)).items.single()
        assertFalse(prefs.getString("seat").orEmpty().contains("private-url"))
        assertEquals(first, work.restore(2, 44L).items.single())
        now = first.dueAt
        return first.id
    }

    @Test fun checkInUpdatesQuietPresenceAndConfirmedDepartureClearsIt() = runTest {
        val id = start()
        prefs.putString(LibraryReminderWork.DESK_CONFIRMED_AT, "999")
        val result = assertNotNull(work.collect(id, { true }) {
            Result.success(booking.copy(statusText = "使用中", actionUrls = emptyMap()))
        })
        assertTrue(result.refreshSeat && result.cancel && result.current())
        assertNull(result.alert)
        assertNull(result.next)
        assertNull(prefs.getString(LibraryReminderWork.DESK_CONFIRMED_AT))
        val seat = Json.decodeFromString<LibrarySeatFact>(checkNotNull(prefs.getString("seat")))
        assertEquals(now, AutoQuietPolicy.libraryConfirmedAt(seat, null))
        val next = assertNotNull(work.observe(booking.copy(seatId = "B201"), null, 2, 44L)).items.single()
        now = next.dueAt
        assertTrue(assertNotNull(work.collect(next.id, { true }) { Result.success(null) }).cancel)
        assertNull(prefs.getString("seat"))
    }

    @Test fun refreshOfSameBookingKeepsForegroundTimestampAndHandsOffNextCheck() = runTest {
        val id = start()
        val refreshedAt = now + 1
        val result = assertNotNull(work.collect(id, { true }) {
            now = refreshedAt
            val plan = assertNotNull(work.observe(booking, null, 2, 44L))
            assertEquals(id, plan.items.single().id)
            assertFalse(plan.cancel)
            now++
            Result.success(booking)
        })
        assertNotNull(result.alert)
        assertTrue(result.current())
        assertFalse(result.cancel || result.refreshSeat)
        val next = assertNotNull(result.next)
        assertEquals(2, next.attempt)
        assertEquals(id xor 1, next.id)
        assertEquals(next, work.restore(2, 44L).items.single())
        val seat = Json.decodeFromString<LibrarySeatFact>(checkNotNull(prefs.getString("seat")))
        assertEquals(refreshedAt, seat.at)
        assertNull(work.collect(id, { true }) { error("旧任务不应重复取数") })
    }

    @Test fun failedReadPreservesSeatAndLateResponseCannotOverwriteForegroundChange() = runTest {
        val id = start()
        val original = prefs.getString("seat")
        val retry = assertNotNull(work.collect(id, { true }) { Result.failure(Exception("offline")) })
        assertFalse(retry.refreshSeat || retry.cancel)
        assertEquals(original, prefs.getString("seat"))
        val next = assertNotNull(retry.next)
        assertEquals(1, next.attempt)
        now = next.dueAt
        assertNull(work.collect(next.id, { true }) {
            work.observe(booking.copy(seatId = "B201"), null, 2, 44L)
            Result.success(null)
        })
        assertFalse(retry.current())
        assertEquals("B201", work.restore(2, 44L).items.single().seat)
        assertTrue(work.restore(2, now + 1).items.isEmpty())
    }
}
