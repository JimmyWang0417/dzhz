package com.xjtu.toolbox.plugin

import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.*

class PluginDownloadTest {
    private val entry = MarketEntry("test", "Example", "", true, "1", "Example",
        download = "https://example.org/release", mirrors = listOf("https://mirror.example.org/file"),
        sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")

    @Test fun followsHttpsRedirectAndRetriesBadDigestWithoutCredentials() = runTest {
        val hosts = mutableListOf<String>()
        val client = KtorPluginCatalog(MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
            hosts += request.url.host
            when (request.url.host) {
                "example.org" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://cdn.example.org/data"))
                "cdn.example.org" -> respond("wrong")
                "mirror.example.org" -> respond("abc")
                else -> fail()
            }
        }, { null }, {})
        try {
            assertEquals("abc", client.download(entry).decodeToString())
            assertEquals(listOf("example.org", "cdn.example.org", "mirror.example.org"), hosts)
        } finally { client.close() }
    }

    @Test fun invalidRedirectsNeverReachSecondHost() = runTest {
        for (target in listOf("http://example.org/file", "https://a:b@example.org/file")) {
            var calls = 0
            val client = KtorPluginCatalog(MockEngine {
                assertEquals(1, ++calls)
                respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, target))
            }, { null }, {})
            try {
                assertFailsWith<IllegalArgumentException> { client.download(entry.copy(mirrors = emptyList())) }
                assertEquals(1, calls)
            } finally { client.close() }
        }
    }

    @Test fun limitAndIncompleteResponses() = runTest {
        checkPluginDownloadSize(MAX_PLUGIN_DOWNLOAD_BYTES)
        assertFailsWith<IOException> { checkPluginDownloadSize(MAX_PLUGIN_DOWNLOAD_BYTES + 1) }
        for (size in listOf(4L, MAX_PLUGIN_DOWNLOAD_BYTES + 1)) {
            val client = KtorPluginCatalog(MockEngine {
                respond("abc", headers = headersOf(HttpHeaders.ContentLength, size.toString()))
            }, { null }, {})
            try {
                assertFailsWith<IOException> { client.download(entry.copy(mirrors = emptyList())) }
            } finally { client.close() }
        }
    }

    @Test fun onlyRejectedArtifactsAreDiscardedAndCancellationStopsFallback() = runTest {
        val deleted = mutableListOf<String>()
        val fetch: suspend (String, Long) -> String = { url, _ -> url }
        val result = entry.downloadVerified(fetch, { if (it == entry.download) "" else entry.sha256 }, { deleted += it })
        assertEquals(entry.mirrors.single(), result)
        assertEquals(listOf(entry.download), deleted)
        var count = 0
        assertFailsWith<CancellationException> {
            entry.downloadVerified(fetch, { count++; throw CancellationException() }, { deleted += it })
        }
        assertEquals(1, count)
        assertEquals(listOf(entry.download, entry.download), deleted)
        assertFailsWith<IllegalArgumentException> {
            entry.copy(sha256 = "").downloadVerified({ _, _ -> fail() }, { fail() }, { fail() })
        }
    }
}
