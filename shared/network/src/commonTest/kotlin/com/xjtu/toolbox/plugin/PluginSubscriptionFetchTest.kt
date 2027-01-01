package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.l10n.NetworkStrings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PluginSubscriptionFetchTest {
    private val limit = PluginSubscriptionStore.MAX_RESPONSE_BYTES
    private val url = "https://plugins.example.org/releases.json"

    private suspend fun fetch(engine: MockEngine): String {
        val client = HttpClient(engine) { followRedirects = false }
        return try {
            PluginSubscriptionStore.fetchWithValidatedRedirects(client, url, "application/json")
        } finally {
            client.close()
            engine.close()
        }
    }

    @Test
    fun acceptsExactlyTheByteLimitAfterValidatedRedirect() = runTest {
        withContext(Dispatchers.Default) {
            val payload = "课".repeat(limit / 3) + "x".repeat(limit % 3)
            var calls = 0
            val engine = MockEngine { request ->
                assertEquals("application/json", request.headers[HttpHeaders.Accept])
                if (calls++ == 0) {
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/next.json"))
                } else {
                    assertEquals("/next.json", request.url.encodedPath)
                    respond(payload, headers = headersOf(HttpHeaders.ContentLength, limit.toString()))
                }
            }
            assertEquals(payload, fetch(engine))
            assertEquals(2, calls)
        }
    }

    @Test
    fun rejectsChunkedResponseAsSoonAsItExceedsTheLimit() = runTest {
        withContext(Dispatchers.Default) {
            val stream = ByteChannel()
            val engine = MockEngine { respond(stream, headers = headersOf(HttpHeaders.TransferEncoding, "chunked")) }
            val writer = launch {
                val chunk = ByteArray(64 * 1024) { 32 }
                repeat(limit / chunk.size) { stream.writeFully(chunk) }
                stream.writeFully(ByteArray(limit % chunk.size + 1))
                stream.flush() // No EOF. A bounded reader must stop after the extra byte.
            }
            try {
                val error = assertFailsWith<IOException> { withTimeout(5_000) { fetch(engine) } }
                assertEquals(NetworkStrings.current.repoResponseTooLarge, error.message)
                writer.join()
            } finally {
                stream.cancel(null)
            }
        }
    }

    @Test
    fun refusesOversizedLengthAndKeepsHttpErrorSemantics() = runTest {
        withContext(Dispatchers.Default) {
            val large = MockEngine { respond("", headers = headersOf(HttpHeaders.ContentLength, (limit + 1).toString())) }
            assertEquals(
                NetworkStrings.current.repoResponseTooLarge,
                assertFailsWith<IOException> { fetch(large) }.message,
            )
            val missing = MockEngine { respond("", HttpStatusCode.NotFound) }
            assertEquals(
                NetworkStrings.current.repoHttpError(404),
                assertFailsWith<IOException> { fetch(missing) }.message,
            )
        }
    }

    @Test
    fun rejectsAnInvalidRedirectAndPreservesCallerCancellation() = runTest {
        withContext(Dispatchers.Default) {
            val redirect = MockEngine {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://plugins.example.org/next"))
            }
            assertFailsWith<IllegalArgumentException> { fetch(redirect) }
            val cancelled = MockEngine { throw CancellationException("refresh cancelled") }
            assertFailsWith<CancellationException> { fetch(cancelled) }
        }
    }
}
