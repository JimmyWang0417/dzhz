package com.xjtu.toolbox.plugin

import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.*

class PluginCatalogTest {
    private val url = "https://example.org/market"
    private val json = """{"schema":1,"updatedAt":"A","plugins":[]}"""

    @Test fun cachedAndForcedLoadsUseTheSameSourceAndKeepLastGoodData() = runTest {
        var disk: String? = null
        var count = 0
        val transport = KtorPluginCatalog(MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals("application/json", request.headers[HttpHeaders.Accept])
            count++
            if (count == 1) respond(json) else respond("<html>login</html>")
        }, { disk }, { disk = it })
        try {
            val catalog = transport.catalog
            val first = catalog.load(url, false)
            assertSame(first.index, catalog.load(url, false).index)
            assertEquals(1, count)
            assertNotNull(catalog.load(url, true).staleReason)
            assertEquals(2, count)
            assertEquals("$url\n$json", disk)
            assertNull(catalog.cached("$url/other"))
            assertFailsWith<IOException> { catalog.load("$url/other", false) }
        } finally { transport.close() }
    }

    @Test fun concurrentOpensCoalesceAndCacheWriteFailureIsNonFatal() = runTest {
        var count = 0
        val catalog = PluginCatalog({ null }, { throw IOException("full") }, { "error" }) { _, _ ->
            count++
            yield()
            json
        }
        val results = List(4) { async { catalog.load(url, false) } }.awaitAll()
        assertEquals(1, count)
        assertTrue(results.all { it.index.updatedAt == "A" && it.staleReason == null })
    }

    @Test fun cancellationDoesNotReturnStaleDataOrPublishToMemory() = runTest {
        val catalog = PluginCatalog({ "$url\n$json" }, { fail() }, { "error" }) { _, _ ->
            throw CancellationException("closed")
        }
        assertFailsWith<CancellationException> { catalog.load(url, true) }
        assertNull(catalog.cached(url))
    }

    @Test fun rejectsCredentialsAndCleartextAndDoesNotFollowRedirects() = runTest {
        var count = 0
        val transport = KtorPluginCatalog(MockEngine {
            count++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://other.example/"))
        }, { null }, { fail() })
        try {
            for (address in listOf("http://example.org", "https://user:pass@example.org", url)) {
                assertFailsWith<IOException> { transport.catalog.load(address, false) }
            }
            assertEquals(1, count)
        } finally { transport.close() }
    }
}
