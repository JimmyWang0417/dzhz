package com.xjtu.toolbox.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudyXiaoyiPolicyTest {
    @Test
    fun disabledPolicyIgnoresAllTriggersSilently() {
        val policy = StudyXiaoyiPolicy(enabled = false)
        assertFalse(policy.isEnabled())
        assertEquals(
            StudyXiaoyiPolicy.Decision.Ignore(StudyXiaoyiPolicy.Reason.DISABLED),
            policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, 1_000_000L),
        )
        assertNull(policy.currentState().lastTriggeredAtMs)
        assertEquals(-1, policy.currentState().lineIndex)
    }

    @Test
    fun unsupportedIntentIsRejectedEvenWhenEnabled() {
        val policy = StudyXiaoyiPolicy(enabled = true)
        assertEquals(
            StudyXiaoyiPolicy.Decision.Ignore(StudyXiaoyiPolicy.Reason.INVALID_INTENT),
            policy.evaluate("OtherIntent", 1_000_000L),
        )
        assertNull(policy.currentState().lastTriggeredAtMs)
    }

    @Test
    fun cooldownEnforcesFiveMinuteBoundaryAcrossTriggers() {
        val policy = StudyXiaoyiPolicy(enabled = true)
        val start = 1_000_000L
        val first = policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, start)
        assertEquals(
            StudyXiaoyiPolicy.Decision.Show(
                message = StudyReminder.lines[0],
                autoDismissAtMs = start + 5_000L,
                nextCooldownAtMs = start + 300_000L,
            ),
            first,
        )

        assertEquals(
            StudyXiaoyiPolicy.Decision.Ignore(StudyXiaoyiPolicy.Reason.COOLDOWN),
            policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, start + 299_999L),
        )

        val second = policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, start + 300_000L)
        assertEquals(
            StudyXiaoyiPolicy.Decision.Show(
                message = StudyReminder.lines[1],
                autoDismissAtMs = start + 305_000L,
                nextCooldownAtMs = start + 600_000L,
            ),
            second,
        )
    }

    @Test
    fun rotatesThroughSharedStudyReminderLines() {
        val policy = StudyXiaoyiPolicy(enabled = true)
        val messages = (0..3).map { idx ->
            val decision = policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, idx * 300_000L)
            (decision as StudyXiaoyiPolicy.Decision.Show).message
        }
        assertEquals(
            listOf(
                StudyReminder.lines[0],
                StudyReminder.lines[1],
                StudyReminder.lines[2],
                StudyReminder.lines[0],
            ),
            messages,
        )
    }

    @Test
    fun autoDismissWindowIsExactlyFiveSeconds() {
        val policy = StudyXiaoyiPolicy(enabled = true)
        val shownAt = 10_000L
        assertFalse(policy.shouldDismiss(shownAt, shownAt))
        assertFalse(policy.shouldDismiss(shownAt, shownAt + 4_999L))
        assertTrue(policy.shouldDismiss(shownAt, shownAt + 5_000L))
        assertTrue(policy.shouldDismiss(shownAt, shownAt + 6_500L))
    }

    @Test
    fun disablingStopsTriggersAndReEnablingPreservesCooldown() {
        val policy = StudyXiaoyiPolicy(enabled = true)
        val start = 500_000L
        assertTrue(policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, start) is StudyXiaoyiPolicy.Decision.Show)

        policy.setEnabled(false)
        assertEquals(
            StudyXiaoyiPolicy.Decision.Ignore(StudyXiaoyiPolicy.Reason.DISABLED),
            policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, start + 400_000L),
        )

        policy.setEnabled(true)
        assertEquals(
            StudyXiaoyiPolicy.Decision.Ignore(StudyXiaoyiPolicy.Reason.COOLDOWN),
            policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, start + 100_000L),
        )
        assertTrue(policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, start + 300_000L) is StudyXiaoyiPolicy.Decision.Show)
    }

    @Test
    fun stateContainsOnlyTimestampAndLineIndex() {
        val policy = StudyXiaoyiPolicy(enabled = true)
        policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, 123_456L)
        val state = policy.currentState()
        assertEquals(StudyXiaoyiPolicy.State(lastTriggeredAtMs = 123_456L, lineIndex = 0), state)
        assertEquals("State(lastTriggeredAtMs=123456, lineIndex=0)", state.toString())
    }

    @Test
    fun backwardClockJumpDoesNotPermanentlyLockOutReminders() {
        val policy = StudyXiaoyiPolicy(enabled = true)
        assertTrue(policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, 900_000L) is StudyXiaoyiPolicy.Decision.Show)
        assertTrue(policy.evaluate(StudyXiaoyiPolicy.INTENT_NAME, 100_000L) is StudyXiaoyiPolicy.Decision.Show)
    }
}
