package com.xjtu.toolbox.widget

import android.content.ContextWrapper
import android.content.Intent
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class WidgetRefreshBatchTest {
    private val broadcasts = mutableListOf<Intent>()
    private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun sendBroadcast(intent: Intent) { broadcasts += intent }
    }

    @Test
    fun eachBatchRequestsOneFullSmartRefreshAndReschedulesSwipeOnce() {
        var syncs = 0
        // 换包后的即时刷新和延迟补刷，各自都要执行。
        repeat(2) {
            broadcasts.clear()
            refreshAllWidgets(context) { syncs++ }
            val smart = broadcasts.single { it.action == SmartWidgetUpdater.ACTION_REFRESH }
            assertFalse(smart.getBooleanExtra(SmartWidgetUpdater.EXTRA_REDRAW_ONLY, true))
            val schedules = broadcasts.filter { it.action == ScheduleWidgetUpdater.ACTION_REFRESH }
            assertEquals(2, schedules.size)
            schedules.forEach { assertFalse(it.getBooleanExtra(ScheduleWidgetUpdater.EXTRA_RESET_TO_TODAY, true)) }
        }
        assertEquals(2, syncs)
    }

    @Test
    fun rejectedScheduleBroadcastStillRefreshesSmartWidgetAndSwipeReminders() {
        val restricted = object : ContextWrapper(context) {
            override fun sendBroadcast(intent: Intent) {
                if (intent.action == ScheduleWidgetUpdater.ACTION_REFRESH) throw SecurityException("blocked")
                super.sendBroadcast(intent)
            }
        }
        var syncs = 0
        refreshAllWidgets(restricted) { syncs++ }
        assertEquals(1, broadcasts.count { it.action == SmartWidgetUpdater.ACTION_REFRESH })
        assertEquals(1, syncs)
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotTreatedAsAWidgetFailure() {
        refreshAllWidgets(context) { throw CancellationException("cancelled") }
    }

    @Test
    fun twentyDayChangesOnlyRefreshWidgetsUsingTheSelectedDay() {
        repeat(20) { index ->
            val action = if (index < 10) ScheduleWidgetUpdater.ACTION_DAY_NEXT else ScheduleWidgetUpdater.ACTION_DAY_PREV
            assertTrue(ScheduleWidgetUpdater.handleAction(context, action))
        }
        assertEquals(20, broadcasts.size)
        broadcasts.forEach {
            assertEquals(ScheduleWidget2x2Provider::class.java.name, it.component?.className)
            assertEquals(ScheduleWidgetUpdater.ACTION_REFRESH, it.action)
            assertFalse(it.getBooleanExtra(ScheduleWidgetUpdater.EXTRA_RESET_TO_TODAY, true))
        }
        assertFalse(ScheduleWidgetUpdater.handleAction(context, ScheduleWidgetUpdater.ACTION_REFRESH))
    }
}
