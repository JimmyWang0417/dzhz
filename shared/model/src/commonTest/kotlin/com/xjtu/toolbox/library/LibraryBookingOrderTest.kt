package com.xjtu.toolbox.library

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LibraryBookingOrderTest {
    @Test
    fun resultsAskedBeforeANewerResultOrActionAreDropped() {
        assertTrue(LibraryBookingOrder.accepts(askedAt = 100, acceptedAt = 100, actedAt = 90, now = 200))
        assertFalse(LibraryBookingOrder.accepts(askedAt = 100, acceptedAt = 0, actedAt = 101, now = 200))
        assertFalse(LibraryBookingOrder.accepts(askedAt = 100, acceptedAt = 150, actedAt = 0, now = 200))
    }

    /** 手机时间往回调之后，以前记下的时刻都在将来；拿它比的话，预约状态会一直不更新。 */
    @Test
    fun clockSetBackDoesNotBlockUpdates() {
        assertTrue(LibraryBookingOrder.accepts(askedAt = 100, acceptedAt = 900, actedAt = 800, now = 110))
    }
}
