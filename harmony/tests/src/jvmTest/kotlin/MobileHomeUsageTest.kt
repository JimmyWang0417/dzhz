package com.xjtu.toolbox.home

import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals

class MobileHomeUsageTest {
    private val usage = keyValueStore("mobile-home-usage-test")
    private val candidates = listOf("card", "room", "code", "notice", "score")
    private val fallback = listOf("card", "room", "notice") + candidates

    @Test
    fun firstLaunchUsesTheSameFourSlotsBeforeDeduplicationAsTheApk() {
        usage.clear()
        assertEquals(
            listOf("card", "room", "notice", "card"),
            ServiceUsageTracker.topKeys(candidates, 4, fallback, usage),
        )
    }

    @Test
    fun usageRanksBeforeDefaultsAndTiesKeepCandidateOrder() {
        usage.clear()
        usage.putInt("score", 2)
        usage.putInt("notice", 2)
        usage.putInt("room", 3)
        usage.putInt("unknown", 12)
        assertEquals(
            listOf("room", "notice", "score", "card"),
            ServiceUsageTracker.topKeys(candidates, 4, fallback, usage),
        )
    }
}
