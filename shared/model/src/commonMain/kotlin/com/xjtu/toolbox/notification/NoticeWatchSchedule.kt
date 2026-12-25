package com.xjtu.toolbox.notification

import com.xjtu.toolbox.home.HomeRefreshPolicy
import com.xjtu.toolbox.platform.DeferredTask

/** Scheduling is best effort. A wakeup always rechecks preferences and the shared refresh cursor. */
object NoticeWatchSchedule {
    const val PERIODIC = "notice_watch"
    const val INITIAL = "notice_watch_once"
    const val INTERVAL_MS = HomeRefreshPolicy.NOTICES_MS
    const val FLEX_MS = 60 * 60 * 1000L
    const val BACKOFF_MS = 10 * 60 * 1000L

    enum class Plan { OFF, PERIODIC_ONLY, PERIODIC_AND_INITIAL }

    // Stable IDs preserve scheduled jobs across upgrades. An interval of zero means run once.
    fun tasks(plan: Plan): List<DeferredTask> = listOf(
        DeferredTask(1, PERIODIC, INTERVAL_MS, plan != Plan.OFF),
        DeferredTask(2, INITIAL, 0L, plan == Plan.PERIODIC_AND_INITIAL),
    )

    fun enabled(state: NoticeWatchState): Boolean = state.enabled && state.sources().isNotEmpty()

    fun plan(state: NoticeWatchState, lastSync: () -> Long): Plan = when {
        !enabled(state) -> Plan.OFF
        lastSync() == 0L -> Plan.PERIODIC_AND_INITIAL
        else -> Plan.PERIODIC_ONLY
    }
}
