package com.xjtu.toolbox.ios

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class IosBrowserEventsTest {
    @Test
    fun idlePageChecksHistoryTwelveTimesPerMinuteAndWakesForChanges() = runTest {
        val events = IosBrowserEvents()
        var calls = 0
        val observer = launch {
            events.monitor(observed = true) {
                calls++
                false
            }
        }
        runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(13, calls)

        advanceTimeBy(10L)
        events.changed()
        runCurrent()
        assertEquals(14, calls)
        assertEquals(60_010L, currentTime)
        events.close()
        runCurrent()
        assertTrue(observer.isCompleted)
        events.changed()
        runCurrent()
        assertEquals(14, calls)
    }

    @Test
    fun missingObserverKeepsPreviousProgressAndHistoryTiming() = runTest {
        val events = IosBrowserEvents()
        val times = mutableListOf<Long>()
        launch {
            events.monitor(observed = false) {
                times.add(currentTime)
                times.size == 1
            }
        }
        advanceTimeBy(501L)
        events.close()
        runCurrent()
        assertEquals(listOf(0L, 100L, 500L), times)
    }
}
