package com.xjtu.toolbox.core.net.webdav

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.runTest

class WebDavClientEdgeTest {
    private val testPass = "edge-dav-pass-456"
    private val httpsConfig = WebDavConfig(
        serverUrl = "https://dav.jianguoyun.com/dav/",
        remoteDir = "dzhz-backup",
        username = "alice",
        password = testPass,
    )

    private fun unownedClientOf(engine: MockEngine): WebDavClient {
        val http = createWebDavHttpClient(engine)
        return WebDavClient(clientProvider = { http }, ownsClient = false)
    }

    @Test
    fun uploadRejectsOversizedPayloadAndInvalidLimitBeforeAnyRequest() = runTest {
        var sent = 0
        val client = unownedClientOf(MockEngine {
            sent++
            respond("", HttpStatusCode.Created)
        })

        val oversized = client.upload(httpsConfig, ByteArray(11), maxBytes = 10L)
        assertTrue(oversized.isFailure)
        assertTrue(oversized.exceptionOrNull() is IllegalArgumentException)
        assertTrue(oversized.exceptionOrNull()?.message?.contains("大小上限") == true)

        val invalidLimit = client.upload(httpsConfig, byteArrayOf(1), maxBytes = 0L)
        assertTrue(invalidLimit.isFailure)
        assertTrue(invalidLimit.exceptionOrNull() is IllegalArgumentException)
        assertTrue(invalidLimit.exceptionOrNull()?.message?.contains("大于 0") == true)

        assertEquals(0, sent)

        val exact = client.upload(httpsConfig, ByteArray(10), maxBytes = 10L)
        assertTrue(exact.isSuccess)
        assertEquals(2, sent)
    }

    @Test
    fun catchesNonExceptionThrowableAndSanitizesWhilePropagatingCancellation() = runTest {
        val token = Base64.encode("alice:$testPass".encodeToByteArray())
        val fetchErrorClient = unownedClientOf(MockEngine {
            throw Error("Fail to fetch for $testPass; Authorization: Basic $token")
        })
        val failure = fetchErrorClient.fetchMetadata(httpsConfig)
        assertTrue(failure.isFailure)
        val message = failure.exceptionOrNull()?.message.orEmpty()
        assertTrue("Fail to fetch" in message)
        assertFalse(testPass in message)
        assertFalse(token in message)
        assertTrue("***" in message)
        assertTrue("<redacted>" in message)

        val cancelClient = unownedClientOf(MockEngine {
            throw CancellationException("caller cancelled")
        })
        assertFailsWith<CancellationException> {
            cancelClient.fetchMetadata(httpsConfig)
        }
    }

    @Test
    fun ensureDirPreservesTrailingSpaceInIntermediateSegment() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val client = unownedClientOf(MockEngine { request ->
            calls += request.method.value to request.url.encodedPath
            if (request.method.value == "PROPFIND") respond("", HttpStatusCode.NotFound)
            else respond("", HttpStatusCode.Created)
        })
        val config = httpsConfig.copy(remoteDir = "a /b")
        assertTrue(client.upload(config, byteArrayOf(1, 2, 3)).isSuccess)
        assertEquals(
            listOf(
                "PROPFIND" to "/dav/a%20/b/",
                "MKCOL" to "/dav/a%20/",
                "MKCOL" to "/dav/a%20/b/",
                "PUT" to "/dav/a%20/b/dzhz-archive.zip",
            ),
            calls,
        )

        val base = WebDavUrlPolicy.validateServerUrl("https://dav.jianguoyun.com/dav/").getOrThrow()
        assertEquals("https://dav.jianguoyun.com/dav/a%20/", WebDavUrlPolicy.buildDirUrlFromSegments(base, listOf("a ")))
        assertEquals("https://dav.jianguoyun.com/dav/", WebDavUrlPolicy.buildDirUrlFromSegments(base, emptyList()))
        assertFailsWith<IllegalArgumentException> {
            WebDavUrlPolicy.buildDirUrlFromSegments(base, listOf("a", ".."))
        }
        assertFailsWith<IllegalArgumentException> {
            WebDavUrlPolicy.buildDirUrlFromSegments(base, listOf("a/b"))
        }
        assertFailsWith<IllegalArgumentException> {
            WebDavUrlPolicy.buildDirUrlFromSegments(base, listOf(" "))
        }
    }

    private class CloseTrackingEngine(private val delegate: HttpClientEngine) : HttpClientEngine by delegate {
        var closed: Boolean = false
            private set

        override fun close() {
            closed = true
            delegate.close()
        }
    }

    @Test
    fun ownedClientClosesEngineOnSuccessFailureAndCancellation() = runTest {
        val successEngine = CloseTrackingEngine(MockEngine { respond("", HttpStatusCode.OK) })
        val ownedSuccess = WebDavClient(
            ownsClient = true,
            ownedClientProvider = { createOwnedWebDavClient { successEngine } },
        )
        assertTrue(successEngine.isActive)
        assertTrue(ownedSuccess.fetchMetadata(httpsConfig).isSuccess)
        assertTrue(successEngine.closed)
        successEngine.coroutineContext[Job]?.join()
        assertFalse(successEngine.isActive)
        assertTrue(successEngine.coroutineContext[Job]?.isCompleted == true)

        val failEngine = CloseTrackingEngine(MockEngine { throw Error("Fail to fetch") })
        val ownedFail = WebDavClient(
            clientProvider = { createWebDavHttpClient(failEngine) },
            ownsClient = true,
        )
        assertTrue(ownedFail.fetchMetadata(httpsConfig).isFailure)
        assertTrue(failEngine.closed)
        failEngine.coroutineContext[Job]?.join()
        assertFalse(failEngine.isActive)
        assertTrue(failEngine.coroutineContext[Job]?.isCompleted == true)

        val cancelEngine = CloseTrackingEngine(MockEngine { throw CancellationException("stop") })
        val ownedCancel = WebDavClient(
            ownsClient = true,
            ownedClientProvider = { createOwnedWebDavClient { cancelEngine } },
        )
        assertFailsWith<CancellationException> {
            ownedCancel.fetchMetadata(httpsConfig)
        }
        assertTrue(cancelEngine.closed)
        cancelEngine.coroutineContext[Job]?.join()
        assertFalse(cancelEngine.isActive)
        assertTrue(cancelEngine.coroutineContext[Job]?.isCompleted == true)
    }

    @Test
    fun unownedClientDoesNotCloseExternalEngine() = runTest {
        val engine = CloseTrackingEngine(MockEngine { respond("", HttpStatusCode.OK) })
        val http = createWebDavHttpClient(engine)
        val client = WebDavClient(clientProvider = { http }, ownsClient = false)
        assertTrue(client.fetchMetadata(httpsConfig).isSuccess)
        assertTrue(http.isActive)
        assertFalse(engine.closed)
        assertTrue(engine.isActive)
        http.close()
        engine.close()
    }

    @Test
    fun testConnectionFailsWhenRootUrlReturns404() = runTest {
        val client = unownedClientOf(MockEngine {
            respond("", HttpStatusCode.NotFound)
        })
        val subFail = client.testConnection(httpsConfig)
        assertTrue(subFail.isFailure)
        assertTrue(subFail.exceptionOrNull()?.message?.contains("主目录不存在") == true)

        val rootFail = client.testConnection(httpsConfig.copy(remoteDir = ""))
        assertTrue(rootFail.isFailure)
        assertTrue(rootFail.exceptionOrNull()?.message?.contains("主目录不存在") == true)
    }

    @Test
    fun ensureDirSkipsMkcolWhenTargetDirAlreadyExists() = runTest {
        val methods = mutableListOf<String>()
        val client = unownedClientOf(MockEngine { request ->
            methods += request.method.value
            when (request.method.value) {
                "PROPFIND" -> respond("", HttpStatusCode.MultiStatus)
                "PUT" -> respond("", HttpStatusCode.Created)
                else -> error("unexpected method: ${request.method.value}")
            }
        })
        assertTrue(client.upload(httpsConfig, byteArrayOf(1, 2, 3)).isSuccess)
        assertEquals(listOf("PROPFIND", "PUT"), methods)
    }
}
