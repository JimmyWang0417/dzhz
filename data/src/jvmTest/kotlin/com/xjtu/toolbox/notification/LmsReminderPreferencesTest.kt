package com.xjtu.toolbox.notification

import com.xjtu.toolbox.lms.LmsReminderPreferences
import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LmsReminderPreferencesTest {
    @Test
    fun filteringIsOptionalAndInvalidatesOnlyPendingLmsChecks() {
        val store = keyValueStore("lms_filter_test")
        store.clear()
        try {
            val settings = ReminderState(store)
            val messages = LmsReminderPreferences(store)
            val worker = ReminderState(store)
            assertFalse(messages.filterCompletedLms)
            assertFalse(settings.filterCompletedLms)
            settings.setEnabled(ReminderKind.LMS_MESSAGE, true)
            settings.markSeen(ReminderKind.LMS_MESSAGE, listOf("old"))
            settings.filterCompletedLms = true
            settings.filterCompletedLms = true

            assertTrue(messages.filterCompletedLms)
            assertTrue(worker.filterCompletedLms)
            assertFalse(worker.isEnabled(ReminderKind.LMS))
            assertTrue(worker.isEnabled(ReminderKind.LMS_MESSAGE))
            assertEquals(1, worker.generation(ReminderKind.LMS))
            assertEquals(2, worker.generation(ReminderKind.LMS_MESSAGE))
            assertEquals(0, worker.generation(ReminderKind.GRADE))
            assertTrue(worker.hasSeen(ReminderKind.LMS_MESSAGE, "old"))

            settings.filterCompletedLms = false
            assertFalse(messages.filterCompletedLms)
            assertEquals(2, worker.generation(ReminderKind.LMS))
            assertEquals(3, worker.generation(ReminderKind.LMS_MESSAGE))
        } finally {
            store.clear()
        }
    }
}
