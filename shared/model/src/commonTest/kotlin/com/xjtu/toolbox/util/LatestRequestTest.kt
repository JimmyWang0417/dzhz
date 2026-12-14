package com.xjtu.toolbox.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LatestRequestTest {

    @Test
    fun oldRoundResultArrivingLateIsDropped() = runTest {
        val requests = LatestRequest(this)
        val old = CompletableDeferred<String>()
        val landed = mutableListOf<String>()

        requests.restart {
            val r = old.await()
            if (isCurrent) landed += r
        }
        runCurrent()
        requests.restart { landed += "new" }
        runCurrent()
        old.complete("old")
        runCurrent()

        assertEquals(listOf("new"), landed)
    }

    @Test
    fun pageLaunchedInOldRoundIsCancelledByRestart() = runTest {
        val requests = LatestRequest(this)
        val page2 = CompletableDeferred<Unit>()
        var appended = false

        requests.restart { }
        runCurrent()
        val round = requests.current
        val job = round.launch {
            page2.await()
            appended = true
        }
        runCurrent()
        requests.restart { }
        runCurrent()
        page2.complete(Unit)
        runCurrent()

        assertTrue(job!!.isCancelled)
        assertFalse(appended)
        assertFalse(round.isCurrent)
        assertNull(round.launch { appended = true })
    }

    @Test
    fun cancelInvalidatesWithoutStartingNew() = runTest {
        val requests = LatestRequest(this)
        val round = requests.current
        requests.cancel()
        assertFalse(round.isCurrent)
        assertTrue(requests.current.isCurrent)
    }
}
