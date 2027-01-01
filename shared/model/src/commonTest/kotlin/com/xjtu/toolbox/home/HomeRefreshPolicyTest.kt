package com.xjtu.toolbox.home

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 首页各源的有效期与失败退避，安卓和 iOS 共用。 */
class HomeRefreshPolicyTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun fetch(succeeded: Long, failed: Long? = null, early: Boolean = false) =
        HomeRefreshPolicy.shouldFetch(now, now - succeeded, failed?.let { HomeRest(now - it, HomeRefreshPolicy.FAILURE_RETRY_MS) }, 10 * minute, early)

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
    fun failureAfterSuccessIsRetriedBeforeTheNormalInterval() {
        val day = 24 * 60 * minute
        fun due(rest: HomeRest?) = HomeRefreshPolicy.shouldFetch(now, now - 60 * minute, rest, day, early = false)
        assertFalse(due(null))
        assertFalse(due(HomeRest(now - 30 * minute + 1, HomeRefreshPolicy.FAILURE_RETRY_MS)))
        assertTrue(due(HomeRest(now - 30 * minute, HomeRefreshPolicy.FAILURE_RETRY_MS)))
        assertFalse(due(HomeRest(now - 59 * minute, HomeRefreshPolicy.EMPTY_RETRY_MS)))
        assertTrue(due(HomeRest(now - 60 * minute, HomeRefreshPolicy.EMPTY_RETRY_MS)))
    }
}
