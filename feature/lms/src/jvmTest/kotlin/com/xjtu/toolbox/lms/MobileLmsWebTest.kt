package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.*
import kotlin.test.*

class MobileLmsWebTest {
    private val url = "https://example.invalid/homework?id=7"

    @Test fun navigatesOnceAfterWarmUpOrOrdinaryFailure() = runBlocking {
        for (offline in listOf(false, true)) {
            val seen = mutableListOf<AppRoute>()
            openLmsWeb(url, {
                assertTrue(seen.isEmpty())
                if (offline) error("offline")
            }, { seen.add(it) })
            assertEquals(listOf<AppRoute>(AppRoute.Browser(url)), seen)
        }
    }

    @Test fun stalePageNeverStartsOrFinishesTheLoginHandoff() = runBlocking {
        openLmsWeb(url, { fail("stale login") }, { fail("stale open") }) { false }
        for (failure in listOf(false, true)) {
            var current = true
            openLmsWeb(url, {
                current = false
                if (failure) error("expired")
            }, { fail("previous account") }) { current }
        }
    }

    @Test fun cancelledLoginDoesNotNavigate() = runBlocking {
        assertFailsWith<CancellationException> {
            openLmsWeb(url, { throw CancellationException() }, { fail("cancelled") })
        }
        Unit
    }

    @Test fun leavingDuringWarmUpSuppressesEvenALateSuccess() = runBlocking {
        val worker = launch { openLmsWeb(url, { currentCoroutineContext().cancel() }, { fail("late open") }) }
        worker.join()
        assertTrue(worker.isCancelled)
    }

    @Test fun leavingHomeworkWhileCourseRouteStaysVisibleDropsNavigation() = runBlocking {
        data class Detail(val id: Int)
        val origin = Detail(7)
        var current: Detail? = origin
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val worker = launch {
            openLmsWeb(url, {
                started.complete(Unit)
                finish.await()
            }, { fail("old homework opened") }) { current === origin }
        }
        started.await()
        current = null
        openLmsWeb(url, { fail("not on detail") }, { fail("unexpected open") }) { current === origin }
        current = Detail(7)
        finish.complete(Unit)
        worker.join()
    }

    @Test fun homeworkReturnReplacesInFlightDetail() = runBlocking {
        val requests = LmsDetailRequests(this) { true }
        val release = CompletableDeferred<Unit>()
        val seen = mutableListOf<String>()
        requests.load { valid ->
            withContext(NonCancellable) { release.await() }
            if (valid()) seen.add("old")
        }
        yield()
        requests.load { fail("duplicate") }
        requests.cancel()
        requests.load { valid -> if (valid()) seen.add("new") }
        yield()
        assertEquals(listOf("new"), seen)
        release.complete(Unit)
        yield()
        assertEquals(listOf("new"), seen)
    }

    @Test fun homeworkRejectsLostSessionAndSameAccountRelogin() = runBlocking {
        var current = true
        val epoch = AccountContext.switchEpoch
        try {
            val requests = LmsDetailRequests(this) { current }
            requests.load { valid ->
                assertTrue(valid())
                current = false
                assertFalse(valid())
                current = true
                AccountContext.advanceSwitchEpoch()
                assertFalse(valid())
                assertFalse(requests.ownsAccount())
            }
            yield()
            requests.load { fail("stale account") }
        } finally {
            AccountContext.switchEpoch = epoch
        }
    }
}
