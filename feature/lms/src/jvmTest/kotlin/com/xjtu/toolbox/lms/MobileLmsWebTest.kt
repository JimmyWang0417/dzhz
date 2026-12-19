package com.xjtu.toolbox.lms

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
}
