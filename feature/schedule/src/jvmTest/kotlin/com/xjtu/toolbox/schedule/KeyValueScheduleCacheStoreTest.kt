package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeyValueScheduleCacheStoreTest {
    private val previous = keyValueStoreRootOverride

    @BeforeTest fun setUp() { keyValueStoreRootOverride = Files.createTempDirectory("schedule-cache-").toFile() }
    @AfterTest fun tearDown() { keyValueStoreRootOverride = previous }

    @Test
    fun `过期的读不到，断网兜底仍读得到`() {
        var now = 1_000L
        val cache = KeyValueScheduleCacheStore(keyValueStore("stale_probe"), nowMs = { now })
        cache.writeJson("yellow_page", "[1]")
        now += 10_000
        assertNull(cache.readJson("yellow_page", ttlMs = 5_000))
        assertEquals("[1]", cache.readJsonStale("yellow_page"))
        assertEquals(10_000, cache.ageMsOfJson("yellow_page"))
    }
}
