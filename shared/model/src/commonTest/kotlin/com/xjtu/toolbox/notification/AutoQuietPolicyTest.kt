package com.xjtu.toolbox.notification

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoQuietPolicyTest {
    private val minute = 60_000L

    @Test
    fun pollingAReservationDoesNotExtendDeskSilence() {
        val seat = com.xjtu.toolbox.library.LibrarySeatFact("A1", "A", "已预约", emptyList(), 89 * minute)
        fun until(now: Long, confirmed: Long?) = AutoQuietPolicy.bulletinUntil(true, false, now, null, seat, confirmed)
        assertNull(until(89 * minute, null))
        assertEquals(90 * minute, until(89 * minute, 0L))
        assertNull(until(90 * minute, 0L))
        assertEquals(179 * minute, until(90 * minute, 89 * minute))
    }

    @Test
    fun anExpiredConfirmationIsStillWorthCheckingUntilClosing() {
        val seated = 0L // 校园时间 08:00
        assertFalse(AutoQuietPolicy.libraryRefreshDue(29 * minute, seated, null))
        assertTrue(AutoQuietPolicy.libraryRefreshDue(30 * minute, seated, null))

        // 90 分钟没确认上：不再算在馆，但仍要去问，不能就此放弃
        val expired = 100 * minute
        assertNull(AutoQuietPolicy.libraryUntil(expired, seated))
        assertTrue(AutoQuietPolicy.libraryRefreshDue(expired, seated, 60 * minute))
        assertFalse(AutoQuietPolicy.libraryRefreshDue(expired, seated, 80 * minute))

        val closing = 15 * 60 * minute
        assertTrue(AutoQuietPolicy.libraryRefreshDue(closing - 1, seated, null))
        assertFalse(AutoQuietPolicy.libraryRefreshDue(closing, seated, null))
        assertFalse(AutoQuietPolicy.libraryRefreshDue(24 * 60 * minute, seated, null))
    }

    @Test
    fun aFailedCheckWaitsAnotherRoundInsteadOfRepeatingAtOnce() {
        assertEquals(30 * minute, AutoQuietPolicy.libraryRefreshAt(0L, 0L, null))
        assertEquals(60 * minute, AutoQuietPolicy.libraryRefreshAt(30 * minute, 0L, 30 * minute))
        assertEquals(90 * minute, AutoQuietPolicy.libraryRefreshAt(60 * minute, 0L, 60 * minute))
        assertNull(AutoQuietPolicy.libraryUntil(90 * minute, 0L))
        assertEquals(130 * minute, AutoQuietPolicy.libraryRefreshAt(100 * minute, 0L, 100 * minute))
    }

    @Test
    fun rechecksStayWithinTheVisitEvenIfTheClockChanges() {
        val closing = 15 * 60 * minute // 校园时间 23:00
        val before = closing - 31 * minute
        assertEquals(closing - minute, AutoQuietPolicy.libraryRefreshAt(before, 0L, before))
        assertNull(AutoQuietPolicy.libraryRefreshAt(closing - 30 * minute, 0L, closing - 30 * minute))
        assertNull(AutoQuietPolicy.libraryRefreshAt(closing, 0L, null))
        assertNull(AutoQuietPolicy.libraryRefreshAt(0L, minute, null))
    }
}
