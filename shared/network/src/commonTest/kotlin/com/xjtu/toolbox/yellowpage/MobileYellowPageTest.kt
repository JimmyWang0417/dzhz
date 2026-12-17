package com.xjtu.toolbox.yellowpage

import com.xjtu.toolbox.schedule.ScheduleCacheStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class MobileYellowPageTest {
    private class Store : ScheduleCacheStore {
        var json: String? = null
        var stale = false
        override fun readJson(key: String, ttlMs: Long): String? {
            assertEquals(YellowPageApi.CACHE_KEY, key)
            assertEquals(86_400_000L, ttlMs)
            return json.takeUnless { stale }
        }
        override fun writeJson(key: String, json: String) { this.json = json }
        override fun readJsonStale(key: String) = json
        override fun dropJson(key: String) { json = null }
        override fun ageMsOfJson(key: String) = null
    }

    @Test fun cacheIsOwnerBoundAndCorruptionIsAMiss() {
        val a = Store()
        val b = Store()
        val cache = MobileYellowPageCache(a)
        cache.write(YellowPageData(updateTime = "fixture"))
        assertEquals("fixture", cache.read()?.updateTime)
        assertNull(MobileYellowPageCache(b).readStale())
        a.stale = true
        assertNull(cache.read())
        assertEquals("fixture", cache.readStale()?.updateTime)
        a.json = "{"
        assertNull(cache.readStale())
    }

    @Test fun cancelledRequestCannotFallBackToStaleDataOrWritePartialResult() = runTest {
        for (cancelAt in 1..2) {
            val store = Store()
            MobileYellowPageCache(store).write(YellowPageData(updateTime = "old"))
            var calls = 0
            val client = HttpClient(MockEngine {
                if (++calls == cancelAt) throw CancellationException("cancel")
                respond("""{"d":{"categories":[],"departments":[]}}""")
            })
            try {
                val api = mobileYellowPageApi(client, store)
                assertEquals("old", api.getData().updateTime)
                assertEquals(0, calls)
                assertFailsWith<CancellationException> { api.getData(forceRefresh = true) }
                assertEquals(cancelAt, calls)
                assertEquals("old", MobileYellowPageCache(store).read()?.updateTime)
            } finally {
                client.close()
            }
        }
    }
}
