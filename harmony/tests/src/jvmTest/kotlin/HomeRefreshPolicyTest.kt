package com.xjtu.toolbox.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeRefreshPolicyTest {
    @Test fun openingAgainKeepsEachFeedsOwnExpiry() {
        val start = 123L
        val fourHours = 4 * 60 * 60 * 1000L
        val day = 24 * 60 * 60 * 1000L
        assertEquals(fourHours, HomeRefreshPolicy.NOTICES_MS)
        assertEquals(day, HomeRefreshPolicy.LMS_MS)
        for (ttl in listOf(fourHours, day)) {
            assertTrue(HomeRefreshPolicy.due(start, null, ttl))
            assertFalse(HomeRefreshPolicy.due(start, start, ttl))
            assertFalse(HomeRefreshPolicy.due(start + ttl - 1, start, ttl))
            assertTrue(HomeRefreshPolicy.due(start + ttl, start, ttl))
            assertTrue(HomeRefreshPolicy.due(start, start, ttl, coldWithoutContent = true))
        }
        assertFalse(HomeRefreshPolicy.due(start + fourHours, start, day))
    }

    @Test fun earlyRefreshDoesNotRepeatWithinThirtySecondsOrExtendShorterTtl() {
        val ttl = HomeRefreshPolicy.interval(HomeRefreshPolicy.NOTICES_MS, early = true)
        assertFalse(HomeRefreshPolicy.due(30_000L, 1L, ttl))
        assertTrue(HomeRefreshPolicy.due(30_001L, 1L, ttl))
        assertEquals(10L, HomeRefreshPolicy.interval(10L, early = true))
        assertEquals(HomeRefreshPolicy.LMS_MS, HomeRefreshPolicy.interval(HomeRefreshPolicy.LMS_MS, early = false))
    }
}
