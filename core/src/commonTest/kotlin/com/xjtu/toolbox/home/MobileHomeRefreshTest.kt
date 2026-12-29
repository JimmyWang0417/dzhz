package com.xjtu.toolbox.home

import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.fail

class MobileHomeRefreshTest {
    @Test fun onlyAcceptedPullsInvalidateNetworkStatus() = runTest {
        val requests = MobileHomeRefresh()
        requests.request(false)
        assertEquals(0L, requests.manualRevision)
        requests.request(true)
        requests.request(true)
        assertEquals(1L, requests.manualRevision)
        requests.consume(assertNotNull(requests.pending)) {}
        requests.request(true)
        assertEquals(2L, requests.manualRevision)
    }

    @Test fun returnDoesNotOverridePullAndCancellationStopsSpinner() = runTest {
        val control = MobileHomeRefresh()
        control.request(true)
        val first = assertNotNull(control.pending)
        control.request(false, AppRoute.EmptyRoom)
        assertSame(first, control.pending)
        assertFailsWith<CancellationException> {
            control.consume(first) { throw CancellationException() }
        }
        assertFalse(control.refreshing)
        assertNull(control.pending)
        control.consume(first) { fail("already handled") }
    }

    @Test fun remountDoesNotReplayAConsumedReturnOrDropTheNextOne() = runTest {
        val requests = MobileHomeRefresh()
        val refreshed = mutableListOf<AppRoute?>()
        requests.request(false, AppRoute.Attendance)
        val first = assertNotNull(requests.pending)
        requests.consume(first) {
            refreshed += it.from
            requests.request(false, AppRoute.Library)
        }
        requests.consume(first) { fail("stale return") }
        requests.consume(assertNotNull(requests.pending)) { refreshed += it.from }
        assertNull(requests.pending)
        assertEquals(listOf<AppRoute?>(AppRoute.Attendance, AppRoute.Library), refreshed)
    }
}
