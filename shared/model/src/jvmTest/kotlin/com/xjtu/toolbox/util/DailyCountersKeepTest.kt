package com.xjtu.toolbox.util

import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import kotlinx.datetime.LocalDate
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DailyCountersKeepTest {
    private val previous = keyValueStoreRootOverride

    @BeforeTest fun setUp() { keyValueStoreRootOverride = Files.createTempDirectory("daily-counters-").toFile() }
    @AfterTest fun tearDown() { keyValueStoreRootOverride = previous }

    @Test
    fun `次年底重算年度手账时，前一年年初的记录还在`() {
        val counters = DailyCounters("keep_${System.nanoTime()}")
        counters.add("open", 3, LocalDate(2026, 1, 1))
        counters.add("open", 1, LocalDate(2027, 12, 25))
        assertEquals(3L, counters.between(LocalDate(2026, 1, 1), LocalDate(2026, 12, 31)).sumOf { it.third })
    }
}
