package com.xjtu.toolbox.notification

import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.*

class NoticeWatchScheduleTest {
    private val state = NoticeWatchState(keyValueStore("notice_schedule_test").also { it.clear() })

    @Test fun onlyFirstSyncAddsImmediateWork() {
        assertEquals(NoticeWatchSchedule.Plan.PERIODIC_AND_INITIAL, NoticeWatchSchedule.plan(state) { 0L })
        assertEquals(NoticeWatchSchedule.Plan.PERIODIC_ONLY, NoticeWatchSchedule.plan(state) { 1L })
        assertEquals(14_400_000L, NoticeWatchSchedule.INTERVAL_MS)
        assertEquals(3_600_000L, NoticeWatchSchedule.FLEX_MS)
        assertEquals(600_000L, NoticeWatchSchedule.BACKOFF_MS)
    }

    @Test fun emptySourcesAndDisabledSwitchCancelBothKindsOfWork() {
        state.setSources(emptySet())
        assertEquals(NoticeWatchSchedule.Plan.OFF, NoticeWatchSchedule.plan(state) { fail("no active sources") })
        state.setSources(setOf(NotificationSource.OA))
        state.enabled = false
        assertEquals(NoticeWatchSchedule.Plan.OFF, NoticeWatchSchedule.plan(state) { fail("disabled") })
        assertFalse(NoticeWatchSchedule.enabled(state))
    }
}
