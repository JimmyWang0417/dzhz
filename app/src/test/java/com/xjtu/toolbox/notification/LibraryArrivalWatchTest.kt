package com.xjtu.toolbox.notification

import com.xjtu.toolbox.library.LibrarySeatFact
import com.xjtu.toolbox.library.MyBookingInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 到馆复查只在「人还没进馆」时排：待做入馆签到或返座签到；签到完、取消、过期都停。 */
class LibraryArrivalWatchTest {
    @Test
    fun resumesOnlyRecentWaitingBookingsWithoutResettingTheRetryBudget() {
        val fact = LibrarySeatFact("A101", "", "已预约", emptyList(), 1L)
        assertEquals(1, LibraryArrivalWatch.resumeAttempt(fact, 1L))
        assertEquals(20, LibraryArrivalWatch.resumeAttempt(fact.copy(status = "暂离"), 1L + 59 * 60_000L))
        assertNull(LibraryArrivalWatch.resumeAttempt(fact, 1L + 60 * 60_000L))
        assertNull(LibraryArrivalWatch.resumeAttempt(fact.copy(status = "使用中"), 10L))
        assertNull(LibraryArrivalWatch.resumeAttempt(fact, 0L))
        assertNull(LibraryArrivalWatch.resumeAttempt(null, 10L))
    }

    private fun booking(status: String?, vararg actions: String) =
        MyBookingInfo(seatId = "A101", area = "北楼", statusText = status, actionUrls = actions.associateWith { "/$it" })

    @Test
    fun waitsWhileCheckInOrReturnIsPending() {
        assertTrue(LibraryArrivalWatch.waiting(booking("已预约", LibraryReminderWorker.ACTION_CHECK_IN, "取消预约")))
        assertTrue(LibraryArrivalWatch.waiting(booking("暂离", LibraryReminderWorker.ACTION_RETURN)))
    }

    @Test
    fun waitsForKnownPendingStatesEvenWithoutSignInActions() {
        assertTrue(LibraryArrivalWatch.waiting(booking("已预约", "取消预约")))
        assertTrue(LibraryArrivalWatch.waiting(booking("暂离")))
    }

    @Test
    fun fallsBackToCheckInActionsWhenStatusIsUnknown() {
        assertTrue(LibraryArrivalWatch.waiting(booking(null, LibraryReminderWorker.ACTION_CHECK_IN)))
        assertTrue(LibraryArrivalWatch.waiting(booking(null, LibraryReminderWorker.ACTION_RETURN)))
        assertFalse(LibraryArrivalWatch.waiting(booking(null, "取消预约")))
    }

    @Test
    fun stopsOnceInsideCancelledOrGone() {
        assertFalse(LibraryArrivalWatch.waiting(booking("使用中", "中途离开", "离馆")))
        assertFalse(LibraryArrivalWatch.waiting(booking("使用中", LibraryReminderWorker.ACTION_RETURN)))
        assertFalse(LibraryArrivalWatch.waiting(booking("已取消", LibraryReminderWorker.ACTION_CHECK_IN)))
        assertFalse(LibraryArrivalWatch.waiting(null))
    }
}
