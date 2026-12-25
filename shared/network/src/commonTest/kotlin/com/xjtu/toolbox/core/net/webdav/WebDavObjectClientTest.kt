package com.xjtu.toolbox.core.net.webdav

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondRedirect
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class WebDavObjectClientTest {
    private val config = WebDavConfig(
        serverUrl = "https://dav.jianguoyun.com/dav/",
        remoteDir = "dzhz-backup",
        username = "alice",
        password = "obj-test-password",
    )

    private fun clientOf(engine: MockEngine): WebDavClient {
        val http = createWebDavHttpClient(engine)
        return WebDavClient(clientProvider = { http }, ownsClient = false)
    }

    @Test
    fun getObjectReturnsPayloadOrNotFoundOrRejectsOversize() = runTest {
        assertEquals(15 * 60_000L, TRANSFER_TIMEOUT_MS)
        val body = "hello-sync".encodeToByteArray()
        val okClient = clientOf(MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/dav/dzhz-backup/sync/state.json", request.url.encodedPath)
            assertEquals(TRANSFER_TIMEOUT_MS, request.getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis)
            respond(
                content = ByteReadChannel(body),
                status = HttpStatusCode.OK,
                headers = headersOf(
                    HttpHeaders.ETag to listOf("\"etag-2\""),
                    HttpHeaders.LastModified to listOf("Thu, 24 Dec 2026 12:00:00 GMT"),
                ),
            )
        })
        val res = okClient.getObject(config, "sync/state.json").getOrThrow()
        assertContentEquals(body, res.bytes)
        assertEquals("\"etag-2\"", res.etag)
        assertEquals("Thu, 24 Dec 2026 12:00:00 GMT", res.lastModified)

        val missing = clientOf(MockEngine {
            respond("", HttpStatusCode.NotFound)
        }).getObject(config, "sync/missing.json")
        assertTrue(missing.isFailure)
        assertIs<WebDavNotFoundException>(missing.exceptionOrNull())

        val tooBigStream = okClient.getObject(config, "sync/state.json", maxBytes = body.size.toLong() - 1)
        assertTrue(tooBigStream.isFailure)
        assertTrue(tooBigStream.exceptionOrNull()?.message?.contains("大小上限") == true)

        val tooBigHeader = clientOf(MockEngine {
            respond(
                content = byteArrayOf(1),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentLength to listOf("50")),
            )
        }).getObject(config, "sync/big.bin", maxBytes = 10L)
        assertTrue(tooBigHeader.isFailure)
        assertTrue(tooBigHeader.exceptionOrNull()?.message?.contains("大小上限") == true)
    }

    @Test
    fun headObjectHandles200And404() = runTest {
        val found = clientOf(MockEngine { request ->
            assertEquals(HttpMethod.Head, request.method)
            assertEquals("/dav/dzhz-backup/meta/info.json", request.url.encodedPath)
            respond(
                content = "",
                status = HttpStatusCode.OK,
                headers = headersOf(
                    HttpHeaders.ContentLength to listOf("128"),
                    HttpHeaders.ETag to listOf("\"head-1\""),
                ),
            )
        }).headObject(config, "meta/info.json").getOrThrow()
        assertTrue(found.exists)
        assertEquals("info.json", found.fileName)
        assertEquals(128L, found.sizeBytes)
        assertEquals("\"head-1\"", found.etag)

        val missing = clientOf(MockEngine {
            respond("", HttpStatusCode.NotFound)
        }).headObject(config, "meta/gone.json").getOrThrow()
        assertFalse(missing.exists)
        assertEquals("gone.json", missing.fileName)
    }

    @Test
    fun putObjectEnsuresNestedDirsSendsConditionHeadersAndMaps412() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        var seenIfMatch: String? = null
        var seenIfNoneMatch: String? = null
        var seenType: String? = null
        var seenBody: ByteArray? = null
        val payload = """{"ok":true}""".encodeToByteArray()

        val client = clientOf(MockEngine { request ->
            calls += request.method.value to request.url.encodedPath
            when (request.method.value) {
                "PROPFIND" -> respond("", HttpStatusCode.NotFound)
                "MKCOL" -> respond("", HttpStatusCode.Created)
                "PUT" -> {
                    assertEquals(
                        TRANSFER_TIMEOUT_MS,
                        request.getCapabilityOrNull(HttpTimeoutCapability)?.requestTimeoutMillis,
                    )
                    seenIfMatch = request.headers[HttpHeaders.IfMatch]
                    seenIfNoneMatch = request.headers[HttpHeaders.IfNoneMatch]
                    seenType = request.body.contentType?.toString()
                    seenBody = request.body.toByteArray()
                    respond("", HttpStatusCode.Created, headersOf(HttpHeaders.ETag to listOf("\"new-etag\"")))
                }
                else -> error("unexpected method: ${request.method.value}")
            }
        })
        val meta = client.putObject(
            config = config,
            relativePath = "devices/node 1/state.json",
            bytes = payload,
            contentType = ContentType.Application.Json,
            ifMatch = "\"old-etag\"",
            ifNoneMatch = "*",
        ).getOrThrow()
        assertEquals(
            listOf(
                "PROPFIND" to "/dav/dzhz-backup/devices/node%201/",
                "MKCOL" to "/dav/dzhz-backup/",
                "MKCOL" to "/dav/dzhz-backup/devices/",
                "MKCOL" to "/dav/dzhz-backup/devices/node%201/",
                "PUT" to "/dav/dzhz-backup/devices/node%201/state.json",
            ),
            calls,
        )
        assertEquals("\"old-etag\"", seenIfMatch)
        assertEquals("*", seenIfNoneMatch)
        assertEquals("application/json", seenType)
        assertContentEquals(payload, seenBody)
        assertEquals("state.json", meta.fileName)
        assertEquals("\"new-etag\"", meta.etag)

        val conflict = clientOf(MockEngine { request ->
            if (request.method.value == "PROPFIND") respond("", HttpStatusCode.MultiStatus)
            else respond("", HttpStatusCode.PreconditionFailed)
        }).putObject(config, "state.json", payload, ifMatch = "\"stale\"")
        assertTrue(conflict.isFailure)
        assertIs<WebDavPreconditionFailedException>(conflict.exceptionOrNull())
    }

    @Test
    fun rejectsUnsafeRelativePathsAndControlHeadersBeforeSending() = runTest {
        var sent = 0
        val client = clientOf(MockEngine {
            sent++
            respond("", HttpStatusCode.OK)
        })
        val badPaths = listOf(
            "",
            "/abs.json",
            "dir/",
            "a//b.json",
            ".",
            "..",
            "a/../b.json",
            "a/./b.json",
            "a\\b.json",
            "a/b?x=1",
            "a/b#frag",
            "a/\nb.json",
            " /file.json",
        )
        badPaths.forEach { bad ->
            assertTrue(client.getObject(config, bad).isFailure, "expected reject GET $bad")
            assertTrue(client.headObject(config, bad).isFailure, "expected reject HEAD $bad")
            assertTrue(client.putObject(config, bad, byteArrayOf(1)).isFailure, "expected reject PUT $bad")
            assertTrue(client.deleteObject(config, bad).isFailure, "expected reject DELETE $bad")
        }
        assertTrue(client.putObject(config, "ok.json", byteArrayOf(1), ifMatch = "bad\r\n").isFailure)
        assertTrue(client.putObject(config, "ok.json", byteArrayOf(1), ifNoneMatch = "bad\n").isFailure)
        assertTrue(client.putObject(config, "ok.json", ByteArray(5), maxBytes = 4L).isFailure)
        assertEquals(0, sent)
    }

    @Test
    fun deleteObjectHandles204And404AndGuardsRedirectAndAuth() = runTest {
        val deleted = clientOf(MockEngine { request ->
            assertEquals(HttpMethod.Delete, request.method)
            assertEquals("/dav/dzhz-backup/old.json", request.url.encodedPath)
            respond("", HttpStatusCode.NoContent)
        }).deleteObject(config, "old.json").getOrThrow()
        assertTrue(deleted)

        val absent = clientOf(MockEngine {
            respond("", HttpStatusCode.NotFound)
        }).deleteObject(config, "missing.json").getOrThrow()
        assertFalse(absent)

        val redirected = clientOf(MockEngine {
            respondRedirect("https://evil.example/delete")
        }).deleteObject(config, "old.json")
        assertTrue(redirected.isFailure)
        assertTrue(redirected.exceptionOrNull()?.message?.contains("重定向") == true)

        val authFail = clientOf(MockEngine {
            respond("", HttpStatusCode.Unauthorized)
        }).deleteObject(config, "old.json")
        assertTrue(authFail.isFailure)
        assertTrue(authFail.exceptionOrNull()?.message?.contains("鉴权失败") == true)
    }
}
