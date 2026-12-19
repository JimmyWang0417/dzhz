package com.xjtu.toolbox.sports

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunStartDetectorTest {
    private val detector = RunStartDetector()

    private fun start(base: Long = 0L) {
        assertFalse(detector.observe(base, true, false, 0))
        assertFalse(detector.observe(base + 1000, true, true, 1))
        assertTrue(detector.observe(base + 2000, true, true, 2))
    }

    @Test fun alreadyTickingDocumentAndPausedRecordCannotArm() {
        for (i in 0L..4L) assertFalse(detector.observe(i, true, true, i))
        assertFalse(detector.observe(5, true, false, 4))
        assertFalse(detector.observe(6, true, true, 5))
        assertFalse(detector.observe(7, true, true, 6))
        start(8)
    }

    @Test fun countdownNeedsTwoPositiveSamplesAndUnitsAreOpaque() {
        assertFalse(detector.observe(0, true, false, 0))
        assertFalse(detector.observe(500, true, false, 0))
        assertFalse(detector.observe(1000, true, true, 0))
        assertFalse(detector.observe(2000, true, true, 0))
        assertFalse(detector.observe(3000, true, true, 1000))
        assertTrue(detector.observe(4000, true, true, 2000))
        assertTrue(detector.observe(5000, false, true, 3000))
        assertTrue(detector.observe(6000, true, true, 4000))
    }

    @Test fun eachPreconditionMustBeObservedInForeground() {
        for (hidden in 0..2) {
            val page = RunStartDetector()
            for (i in 0..4) {
                assertFalse(page.observe(i * 1000L, i != hidden, i != 0, i.toLong()))
            }
        }
    }

    @Test fun pauseOrEndStopsEvenInBackgroundAndRequiresFreshIdle() {
        start()
        assertFalse(detector.observe(3000, false, false, 2))
        assertFalse(detector.observe(4000, true, true, 3))
        assertFalse(detector.observe(5000, true, true, 4))
        start(6000)
        assertFalse(detector.observe(9000, false, false, 0))
        assertFalse(detector.observe(10000, true, true, 1))
        assertFalse(detector.observe(11000, true, true, 2))
        start(12000)
        assertFalse(detector.observe(15000, true, false, 0))
    }

    @Test fun reversedOrInvalidClockStopsAndDoesNotAutomaticallyRecover() {
        for (bad in listOf(1L, 0L, -1L, Long.MIN_VALUE)) {
            val page = RunStartDetector()
            page.observe(0, true, false, 0)
            page.observe(1000, true, true, 1)
            assertTrue(page.observe(2000, true, true, 2))
            assertFalse(page.observe(3000, false, true, bad))
            assertFalse(page.observe(4000, true, true, 3))
            assertFalse(page.observe(5000, true, true, 4))
        }
    }

    @Test fun samplingTheSameSecondCannotStartButDoesNotInterruptProgress() {
        assertFalse(detector.observe(0, true, false, 0))
        assertFalse(detector.observe(1000, true, true, 1))
        assertFalse(detector.observe(2000, true, true, 1))
        assertTrue(detector.observe(3000, true, true, 2))
        assertTrue(detector.observe(4000, false, true, 2))
        assertTrue(detector.observe(5000, false, true, 3))
    }

    @Test fun duplicatesCannotExtendTheProgressDeadline() {
        start()
        assertTrue(detector.observe(3000, false, true, 2))
        assertTrue(detector.observe(5000, false, true, 2))
        assertFalse(detector.observe(5001, false, true, 2))
        assertFalse(detector.observe(6000, true, true, 3))
        assertFalse(detector.observe(7000, true, true, 4))
        assertFalse(detector.observe(8000, true, false, 0))
        assertFalse(detector.observe(9000, true, true, 1))
        assertFalse(detector.observe(11000, true, true, 1))
        assertFalse(detector.observe(12001, true, true, 2))
    }

    @Test fun invalidPendingSamplesDiscardTheStartEdge() {
        for (bad in listOf(0L, -1L)) {
            val page = RunStartDetector()
            page.observe(0, true, false, 0)
            page.observe(1, true, true, 1)
            assertFalse(page.observe(2, true, true, bad))
            assertFalse(page.observe(3, true, true, 2))
            assertFalse(page.observe(4, true, true, 3))
        }
    }

    @Test fun expiryAppliesBeforeAndAfterActivation() {
        assertFalse(detector.observe(0, true, false, 0))
        assertFalse(detector.observe(3001, true, true, 1))
        assertFalse(detector.observe(4000, true, true, 2))
        assertFalse(detector.observe(5000, true, false, 0))
        assertFalse(detector.observe(6000, true, true, 1))
        assertFalse(detector.observe(9001, true, true, 2))
        assertFalse(detector.observe(10000, true, false, 0))
        assertFalse(detector.observe(13000, true, true, 1))
        assertTrue(detector.observe(16000, true, true, 2))
        assertTrue(detector.observe(19000, false, true, 3))
        assertFalse(detector.observe(22001, false, true, 4))
        assertFalse(detector.observe(23000, true, true, 5))
        start(24000)
    }

    @Test fun duplicateAndLateCallbacksCannotReplayIdleOrRestart() {
        assertFalse(detector.observe(-1, true, false, 0))
        start()
        assertFalse(detector.observe(2000, true, true, 3))
        assertFalse(detector.observe(1000, true, false, 0))
        assertFalse(detector.observe(3000, true, true, 4))
        assertFalse(detector.observe(4000, true, true, 5))
        start(5000)
        assertFalse(detector.observe(6000, true, true, 3))
        assertFalse(detector.observe(Long.MAX_VALUE, true, true, 4))
    }

    @Test fun externalResetAndDocumentReplacementDoNotShareState() {
        start()
        val next = RunStartDetector()
        assertFalse(next.observe(3000, true, true, 3))
        assertFalse(next.observe(4000, true, true, 4))
        assertTrue(detector.observe(3000, false, true, 3))
        detector.reset()
        detector.reset()
        assertFalse(detector.observe(4000, true, true, 4))
        assertFalse(detector.observe(5000, true, true, 5))
        start(6000)
    }
}
