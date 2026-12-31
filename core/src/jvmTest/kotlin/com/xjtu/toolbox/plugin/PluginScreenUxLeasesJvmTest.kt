package com.xjtu.toolbox.plugin

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PluginScreenUxLeasesJvmTest {
    @Test fun concurrentReleaseSessionAndReleasePluginPreserveCommitOrder() {
        verifySerializedOrder(releaseWholePlugin = false)
        verifySerializedOrder(releaseWholePlugin = true)
    }

    private fun verifySerializedOrder(releaseWholePlugin: Boolean) {
        val delivered = CopyOnWriteArrayList<ScreenUxState>()
        val enteredFirst = CountDownLatch(1)
        val allowFirstToFinish = CountDownLatch(1)
        lateinit var leases: PluginScreenUxLeases
        leases = PluginScreenUxLeases(
            onStateChanged = { state ->
                if (state.keepScreenOn && enteredFirst.count == 1L) {
                    enteredFirst.countDown()
                    assertTrue(allowFirstToFinish.await(5, TimeUnit.SECONDS))
                }
                delivered += state
            },
        )
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit {
                leases.acquireOrUpdate("plugin.alpha", "p1", keepScreenOn = true)
            }
            assertTrue(enteredFirst.await(5, TimeUnit.SECONDS))
            val second = executor.submit {
                if (releaseWholePlugin) {
                    leases.releasePlugin("plugin.alpha")
                } else {
                    leases.releaseSession("plugin.alpha", "p1")
                }
            }
            // Release call must commit immediately and enqueue its notification without overtaking the first callback.
            second.get(5, TimeUnit.SECONDS)
            assertEquals(ScreenUxState(), leases.currentState())
            assertTrue(delivered.isEmpty(), "Second notification must not overtake the first callback")

            allowFirstToFinish.countDown()
            first.get(5, TimeUnit.SECONDS)
            assertEquals(
                listOf(ScreenUxState(keepScreenOn = true), ScreenUxState()),
                delivered.toList(),
            )
        } finally {
            allowFirstToFinish.countDown()
            executor.shutdownNow()
        }
    }
}
