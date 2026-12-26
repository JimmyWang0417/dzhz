package com.xjtu.toolbox.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class StudyReminderTest {
    private val reminder = StudyReminder(setOf("game", "video"))

    @Test fun onlyTheLastForegroundAppCounts() {
        assertNull(reminder.message(0))
        reminder.resumed("game")
        reminder.resumed("reader")
        assertNull(reminder.message(10_000))
        reminder.resumed("video")
        reminder.paused("reader")
        assertNotNull(reminder.message(20_000))
        reminder.paused("video")
        reminder.resumed("reader")
        assertNull(reminder.message(21_000))
    }

    @Test fun navigatingWithinOneAppKeepsTheOriginalDeadline() {
        reminder.resumed("game")
        val first = assertNotNull(reminder.message(0))
        reminder.paused("game")
        reminder.resumed("game")
        assertEquals(first, reminder.message(1_000))
        assertNull(reminder.message(5_000))
    }

    @Test fun splitBatchResumeKeepsTheBubbleOnlyUntilItsOriginalDeadline() {
        reminder.resumed("game")
        val first = assertNotNull(reminder.message(0))
        reminder.paused("game")
        assertEquals(first, reminder.message(1_000))
        reminder.resumed("game")
        assertEquals(first, reminder.message(4_999))
        assertNull(reminder.message(5_000))
        assertNull(reminder.message(299_999))
    }

    @Test fun unconfirmedExitNeverStartsANewCycleWhenCooldownExpires() {
        reminder.resumed("game")
        assertNotNull(reminder.message(0))
        reminder.paused("game")
        assertNull(reminder.message(300_000))
        assertNull(reminder.message(310_000))
        assertNull(reminder.message(320_000))
        reminder.resumed("video")
        assertNotNull(reminder.message(320_001))
    }

    @Test fun pauseExpiresAfterOneBatchEvenIfRepeated() {
        reminder.resumed("game")
        val first = assertNotNull(reminder.message(0))
        reminder.paused("game")
        assertEquals(first, reminder.message(1_000))
        reminder.paused("game")
        assertNull(reminder.message(2_000))
        reminder.resumed("game")
        assertNull(reminder.message(3_000))
    }

    @Test fun screenLockDuringPendingPauseForgetsTheDeadlineAndTheApp() {
        reminder.resumed("game")
        assertNotNull(reminder.message(0))
        reminder.paused("game")
        assertNotNull(reminder.message(1_000))
        reminder.clearForeground()
        assertNull(reminder.message(1_001))
        reminder.resumed("game")
        assertNull(reminder.message(2_000))
        assertNotNull(reminder.message(300_000))
    }

    @Test fun briefAndRateLimitedAcrossApps() {
        reminder.resumed("game")
        assertNotNull(reminder.message(0))
        assertNull(reminder.message(5_000))
        reminder.resumed("video")
        assertNull(reminder.message(299_999))
        assertNotNull(reminder.message(300_000))
        reminder.dismiss()
        assertNull(reminder.message(301_000))
    }

    @Test fun lockingOrLeavingHidesTheBubbleAndForgetsTheApp() {
        reminder.resumed("game")
        assertNotNull(reminder.message(0))
        reminder.clearForeground()
        assertNull(reminder.message(1))
        assertNull(reminder.message(400_000))
    }
}
