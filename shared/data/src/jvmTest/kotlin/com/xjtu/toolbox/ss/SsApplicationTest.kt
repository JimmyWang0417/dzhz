package com.xjtu.toolbox.ss

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SsApplicationTest {
    @Test fun successfulCheckSavesOnceAndFailedCheckNeverSaves() = runBlocking {
        val calls = mutableListOf<SsActivityEndpoint>()
        submitSsApplication({}) { calls += it }
        assertEquals(listOf(SsActivityEndpoint.CHECK, SsActivityEndpoint.APPLY), calls)
        calls.clear()
        assertFailsWith<IllegalStateException> {
            submitSsApplication({}) { calls += it; error("check failed") }
        }
        assertEquals(listOf(SsActivityEndpoint.CHECK), calls)
    }

    @Test fun accountChangeAfterCheckStopsTheWrite() = runBlocking {
        var current = true
        val calls = mutableListOf<SsActivityEndpoint>()
        assertFailsWith<CancellationException> {
            submitSsApplication({ if (!current) throw CancellationException() }) {
                calls += it
                current = false
            }
        }
        assertEquals(listOf(SsActivityEndpoint.CHECK), calls)
    }

    @Test fun cancelledCheckReturningNormallyDoesNotStartTheWrite() = runBlocking {
        val calls = mutableListOf<SsActivityEndpoint>()
        val job = launch {
            submitSsApplication({}) {
                calls += it
                cancel()
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf(SsActivityEndpoint.CHECK), calls)
    }
}
