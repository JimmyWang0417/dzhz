package com.xjtu.toolbox.plugin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest

class SubscriptionRefreshQueueTest {
    @Test
    fun channelChangesWaitForTheCurrentRefreshWhileManualDuplicatesAreIgnored() = runTest {
        val queue = SubscriptionRefreshQueue(this)
        val finish = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val active = queue.submit {
            finish.await()
            events += "old"
        }
        val beta = queue.submit(afterBetaChange = true) { events += "beta" }
        val manual = queue.submit { events += "duplicate" }
        val stable = queue.submit(afterBetaChange = true) { events += "stable" }

        assertEquals(emptyList<String>(), events)
        finish.complete(Unit)
        joinAll(active, beta, manual, stable)
        assertEquals(listOf("old", "beta", "stable"), events)
    }

    @Test
    fun cancellingTheActiveRefreshAllowsThePendingChannelRefreshToRun() = runTest {
        val queue = SubscriptionRefreshQueue(this)
        val active = queue.submit { awaitCancellation() }
        var refreshed = 0
        val pending = queue.submit(afterBetaChange = true) { refreshed++ }

        active.cancelAndJoin()
        pending.join()
        assertEquals(1, refreshed)
    }
}
