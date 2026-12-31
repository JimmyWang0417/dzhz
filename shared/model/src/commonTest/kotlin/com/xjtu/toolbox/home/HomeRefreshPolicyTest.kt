package com.xjtu.toolbox.home

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 首页各源的有效期与失败退避，安卓和 iOS 共用。 */
class HomeRefreshPolicyTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun fetch(succeeded: Long, failed: Long? = null, early: Boolean = false) =
        HomeRefreshPolicy.shouldFetch(now, now - succeeded, failed?.let { now - it }, 10 * minute, early)

    @Test
    fun failureRestsHalfAnHourEvenWhenDataIsStale() {
        assertTrue(fetch(succeeded = 60 * minute))
        assertFalse(fetch(succeeded = 60 * minute, failed = 29 * minute))
        assertTrue(fetch(succeeded = 60 * minute, failed = 30 * minute))
    }

    @Test
    fun pullingOnlyHelpsWhenNoLoginIsNeeded() {
        assertFalse(fetch(succeeded = 5 * minute))
        assertTrue(fetch(succeeded = 5 * minute, early = true))
        assertTrue(fetch(succeeded = 60 * minute, failed = 5 * minute, early = true))
        assertFalse(fetch(succeeded = 10_000L, early = true))
        assertFalse(fetch(succeeded = 60 * minute, failed = 10_000L, early = true))
    }

    @Test
    fun clockMovedBackDoesNotFreezeTheCard() {
        assertTrue(fetch(succeeded = -60 * minute))
        assertTrue(fetch(succeeded = 60 * minute, failed = -60 * minute))
    }

    @Test
    fun retryStampExpiresAfterTheRetryInterval() {
        val ttl = 5 * minute
        val stamp = HomeRefreshPolicy.retryStamp(now, ttl, failed = true)
        assertFalse(HomeRefreshPolicy.due(now + 30 * minute - 1, stamp, ttl))
        assertTrue(HomeRefreshPolicy.due(now + 30 * minute, stamp, ttl))
    }
}
