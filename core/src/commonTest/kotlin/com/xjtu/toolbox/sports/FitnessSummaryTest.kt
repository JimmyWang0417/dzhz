package com.xjtu.toolbox.sports

import com.xjtu.toolbox.home.HomeRefreshState
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.MobileHomeSummaries
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class FitnessSummaryTest {
    private val cache = object : ScheduleCacheStore {
        private val rows = mutableMapOf<String, String>()
        override fun readJson(key: String, ttlMs: Long) = rows[key]
        override fun readJsonStale(key: String) = rows[key]
        override fun writeJson(key: String, json: String) { rows[key] = json }
        override fun dropJson(key: String) { rows.remove(key) }
        override fun ageMsOfJson(key: String): Long? = null
    }
    private val id = AppRoute.Fitness.id

    @Test fun scoreAppearsDuringRefreshButOnlyCurrentUnchangedSummaryGetsAStamp() = runTest {
        for (scenario in listOf("current", "switched", "cleared", "replaced")) {
            var current = true
            val state = HomeRefreshState()
            state.lock.lock()
            val write = launch(start = CoroutineStart.UNDISPATCHED) {
                state.publishFitness(cache, HomeStat("83"), { if (current) it() }, now = 1000L)
            }
            try {
                assertEquals(HomeStat("83"), MobileHomeSummaries.read(cache, id))
                assertNull(state.last(id))
                when (scenario) {
                    "switched" -> current = false
                    "cleared" -> MobileHomeSummaries.push(cache, AppRoute.Fitness, null)
                    "replaced" -> MobileHomeSummaries.push(cache, AppRoute.Fitness, "90")
                }
            } finally {
                state.lock.unlock()
            }
            write.join()
            assertEquals(if (scenario == "current") 1000L else null, state.last(id), scenario)
        }
    }
}
