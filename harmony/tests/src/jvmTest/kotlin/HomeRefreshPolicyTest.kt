package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.LoginCooldownException
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.PasswordInvalidatedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeRefreshPolicyTest {
    @Test fun silentLoginFailuresRespectTheirScope() {
        assertEquals(HomeRefreshFailure.STOP, homeRefreshFailure(CasGate.ThrottledException("fixture")))
        assertEquals(HomeRefreshFailure.STOP, homeRefreshFailure(PasswordInvalidatedException()))
        assertEquals(HomeRefreshFailure.STOP, homeRefreshFailure(AccountSwitchedException("fixture")))
        assertEquals(HomeRefreshFailure.SKIP, homeRefreshFailure(LoginCooldownException("fixture", 60)))
        assertEquals(HomeRefreshFailure.SKIP, homeRefreshFailure(MfaRequiredException("fixture")))
        assertEquals(HomeRefreshFailure.RETRY, homeRefreshFailure(IllegalStateException("fixture")))
    }

    @Test fun openingAgainKeepsEachFeedsOwnExpiry() {
        val start = 1_800_000_000_000L
        val fourHours = 4 * 60 * 60 * 1000L
        val day = 24 * 60 * 60 * 1000L
        assertEquals(fourHours, HomeRefreshPolicy.NOTICES_MS)
        assertEquals(day, HomeRefreshPolicy.LMS_MS)
        for (ttl in listOf(fourHours, day)) {
            fun due(now: Long, succeededAt: Long = start) =
                HomeRefreshPolicy.shouldFetch(now, succeededAt, null, ttl, early = false)
            assertTrue(due(start, succeededAt = 0L))
            assertFalse(due(start))
            assertFalse(due(start + ttl - 1))
            assertTrue(due(start + ttl))
            assertTrue(due(start - 1))
        }
        assertFalse(HomeRefreshPolicy.shouldFetch(start + fourHours, start, null, day, early = false))
    }

    @Test fun earlyRefreshDoesNotRepeatWithinThirtySecondsOrExtendShorterTtl() {
        fun early(now: Long, ttl: Long = HomeRefreshPolicy.NOTICES_MS) =
            HomeRefreshPolicy.shouldFetch(now, 1L, null, ttl, early = true)
        assertFalse(early(30_000L))
        assertTrue(early(30_001L))
        assertFalse(early(10L, ttl = 10L))
        assertTrue(early(11L, ttl = 10L))
    }

    @Test fun restStartsAtTheLastAttemptAndOverridesTheNormalInterval() {
        val rest = HomeRest(100_000L, HomeRefreshPolicy.FAILURE_RETRY_MS)
        fun retry(after: Long, early: Boolean = false) =
            HomeRefreshPolicy.shouldFetch(rest.at + after, 1L, rest, HomeRefreshPolicy.LMS_MS, early)
        assertFalse(retry(rest.forMs - 1))
        assertTrue(retry(rest.forMs))
        assertFalse(retry(29_999L, early = true))
        assertTrue(retry(30_000L, early = true))
    }
}
