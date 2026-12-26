package com.xjtu.toolbox.notification

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class ScheduleRefreshBatchTest {
    private val initial = ScheduleRefreshVersion("A", 1, 0, 1, null, 0)

    @Test
    fun concurrentEntrancesShareOnlyTheRunningRefresh() = runTest {
        val batch = ScheduleRefreshBatch()
        var runs = 0
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val job = batch.request(this, initial) { runs++; entered.complete(Unit); gate.await() }
        entered.await()
        repeat(3) { assertSame(job, batch.request(this, initial) { runs++ }) }
        gate.complete(Unit)
        job.join()
        assertEquals(1, runs)
        batch.request(this, initial) { runs++ }.join()
        assertEquals(2, runs)
    }

    @Test
    fun changedVersionQueuesTheLastReadAndOldCompletionCannotClearIt() = runTest {
        for (next in listOf(
            initial.copy(account = "B"), initial.copy(accountEpoch = 2), initial.copy(demoGeneration = 1),
            initial.copy(timetable = 2), initial.copy(venueOrders = 1),
        )) {
            val batch = ScheduleRefreshBatch()
            val gate = CompletableDeferred<Unit>()
            val previous = batch.request(this, initial) {}
            var reads = 0
            val latest = batch.request(this, next) { gate.await(); reads++ }
            assertNotSame(previous, latest)
            previous.join()
            assertSame(latest, batch.request(this, next) { error("重复刷新") })
            gate.complete(Unit)
            latest.join()
            assertEquals(1, reads)
        }
    }

    @Test
    fun withdrawalAndCancellationEachAllowNewRequest() = runTest {
        val batch = ScheduleRefreshBatch()
        val old = batch.request(this, initial) {}
        batch.invalidate()
        val fresh = batch.request(this, initial) {}
        assertNotSame(old, fresh)
        fresh.cancelAndJoin()
        assertNotSame(fresh, batch.request(this, initial) {})
    }
}
