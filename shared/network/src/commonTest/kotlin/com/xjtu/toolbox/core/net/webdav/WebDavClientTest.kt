package com.xjtu.toolbox.core.net.webdav

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondRedirect
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class WebDavClientTest {
    private val testPass = "test-dav-pass-123"
    private val httpsConfig = WebDavConfig(
        serverUrl = "https://dav.jianguoyun.com/dav/",
        remoteDir = "dzhz-backup",
        username = "alice",
        password = testPass,
    )

    private fun clientOf(engine: MockEngine): WebDavClient {
        val http = createWebDavHttpClient(engine)
        return WebDavClient(clientProvider = { http }, ownsClient = false)
    }

    private fun basicHeader(user: String, pass: String): String =
        "Basic " + Base64.encode("$user:$pass".encodeToByteArray())

    @Test
    fun configToStringMasksPassword() {
        val filled = httpsConfig.toString()
        assertTrue("password=***" in filled)
        assertFalse(testPass in filled)

        val empty = httpsConfig.copy(password = "").toString()
        assertTrue("password=<empty>" in empty)
    }

    @Test
    fun blocksInsecurePublicHttpAndBadCredentialsBeforeSending() = runTest {
        var sent = 0
        val client = clientOf(MockEngine {
            sent++
            respond("", HttpStatusCode.OK)
        })

        val insecure = client.testConnection(httpsConfig.copy(serverUrl = "http://dav.jianguoyun.com/dav"))
        assertTrue(insecure.isFailure)
        assertTrue(insecure.exceptionOrNull()?.message?.contains("非局域网地址必须使用 HTTPS") == true)

        val badUser = client.upload(httpsConfig.copy(username = "a:b"), byteArrayOf(1))
        assertTrue(badUser.isFailure)

        val badPass = client.fetchMetadata(httpsConfig.copy(password = "line1\nline2"))
        assertTrue(badPass.isFailure)

        assertEquals(0, sent)
    }

    @Test
    fun allowsLocalHttpAndOmitsAuthWhenCredentialsEmpty() = runTest {
        val seen = mutableListOf<HttpRequestData>()
        val client = clientOf(MockEngine { request ->
            seen += request
            when (request.method.value) {
                "PROPFIND" -> respond("", HttpStatusCode.MultiStatus)
                "HEAD" -> respond("", HttpStatusCode.NotFound)
                else -> error("unexpected method: ${request.method.value}")
            }
        })
        val local = WebDavConfig(serverUrl = "http://192.168.1.20:8080/dav/")
        val meta = client.testConnection(local).getOrThrow()
        assertFalse(meta.exists)
        assertEquals(2, seen.size)
        assertNull(seen[0].headers[HttpHeaders.Authorization])
        assertEquals("0", seen[0].headers[HttpHeaders.Depth])
    }

    @Test
    fun testConnectionHandlesMultiStatusMissingDirFallbackAndAuthErrors() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val existingClient = clientOf(MockEngine { request ->
            requests += request
            assertEquals(basicHeader("alice", testPass), request.headers[HttpHeaders.Authorization])
            when (request.method.value) {
                "PROPFIND" -> respond("", HttpStatusCode.MultiStatus)
                "HEAD" -> respond(
                    content = "",
                    status = HttpStatusCode.OK,
                    headers = headersOf(
                        HttpHeaders.ContentLength to listOf("2048"),
                        HttpHeaders.LastModified to listOf("Wed, 24 Dec 2026 10:00:00 GMT"),
                        HttpHeaders.ETag to listOf("\"etag-1\""),
                    ),
                )
                else -> error("unexpected")
            }
        })
        val meta = existingClient.testConnection(httpsConfig).getOrThrow()
        assertTrue(meta.exists)
        assertEquals("dzhz-archive.zip", meta.fileName)
        assertEquals(2048L, meta.sizeBytes)
        assertEquals("Wed, 24 Dec 2026 10:00:00 GMT", meta.lastModified)
        assertEquals("\"etag-1\"", meta.etag)

        val missingDirClient = clientOf(MockEngine { request ->
            if (request.url.encodedPath == "/dav/") respond("", HttpStatusCode.MultiStatus)
            else respond("", HttpStatusCode.NotFound)
        })
        val missingMeta = missingDirClient.testConnection(httpsConfig).getOrThrow()
        assertFalse(missingMeta.exists)
        assertFalse(missingMeta.dirExists)

        val methods = mutableListOf<String>()
        val fallbackClient = clientOf(MockEngine { request ->
            methods += request.method.value
            if (request.method.value == "PROPFIND") respond("", HttpStatusCode.MethodNotAllowed)
            else respond("", HttpStatusCode.NotFound)
        })
        assertFalse(fallbackClient.testConnection(httpsConfig).getOrThrow().exists)
        assertEquals(listOf("PROPFIND", "HEAD"), methods)

        val authFailClient = clientOf(MockEngine {
            respond("", HttpStatusCode.Unauthorized)
        })
        val authErr = authFailClient.testConnection(httpsConfig).exceptionOrNull()?.message.orEmpty()
        assertTrue("鉴权失败" in authErr)
        assertFalse(testPass in authErr)
    }

    @Test
    fun blocksRedirectsWithoutFollowing() = runTest {
        var sent = 0
        val client = clientOf(MockEngine {
            sent++
            respondRedirect("https://evil.example/steal")
        })
        val failures = listOf(
            client.testConnection(httpsConfig),
            client.fetchMetadata(httpsConfig),
            client.upload(httpsConfig, byteArrayOf(1, 2)),
            client.download(httpsConfig),
        )
        failures.forEach { result ->
            assertTrue(result.isFailure)
            assertTrue(
                result.exceptionOrNull()?.message?.contains("服务端返回重定向，已拦截以防凭据泄露") == true,
            )
        }
        assertEquals(4, sent)
    }

    @Test
    fun fetchMetadataReturnsExistsOrNotFoundOrFailure() = runTest {
        val notFound = clientOf(MockEngine {
            respond("", HttpStatusCode.NotFound)
        }).fetchMetadata(httpsConfig).getOrThrow()
        assertFalse(notFound.exists)

        val forbidden = clientOf(MockEngine {
            respond("", HttpStatusCode.Forbidden)
        }).fetchMetadata(httpsConfig)
        assertTrue(forbidden.isFailure)
    }

    @Test
    fun uploadCreatesDirsSequentiallyAndPutsZip() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        var putType: String? = null
        var putBytes: ByteArray? = null
        val payload = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3)

        val client = clientOf(MockEngine { request ->
            calls += request.method.value to request.url.encodedPath
            when (request.method.value) {
                "PROPFIND" -> respond("", HttpStatusCode.NotFound)
                "MKCOL" -> {
                    val code = if (request.url.encodedPath.endsWith("/a/")) {
                        HttpStatusCode.MethodNotAllowed
                    } else {
                        HttpStatusCode.Created
                    }
                    respond("", code)
                }
                "PUT" -> {
                    putType = request.body.contentType?.toString()
                    putBytes = request.body.toByteArray()
                    respond("", HttpStatusCode.Created, headersOf(HttpHeaders.ETag to listOf("\"up-1\"")))
                }
                else -> error("unexpected")
            }
        })
        val config = httpsConfig.copy(remoteDir = "a/我的 备份", fileName = "bak.zip")
        val meta = client.upload(config, payload).getOrThrow()
        assertEquals(
            listOf(
                "PROPFIND" to "/dav/a/%E6%88%91%E7%9A%84%20%E5%A4%87%E4%BB%BD/",
                "MKCOL" to "/dav/a/",
                "MKCOL" to "/dav/a/%E6%88%91%E7%9A%84%20%E5%A4%87%E4%BB%BD/",
                "PUT" to "/dav/a/%E6%88%91%E7%9A%84%20%E5%A4%87%E4%BB%BD/bak.zip",
            ),
            calls,
        )
        assertEquals("application/zip", putType)
        assertContentEquals(payload, putBytes)
        assertTrue(meta.exists)
        assertEquals(payload.size.toLong(), meta.sizeBytes)
        assertEquals("\"up-1\"", meta.etag)

        var rootCalls = 0
        val rootClient = clientOf(MockEngine { request ->
            rootCalls++
            assertEquals(HttpMethod.Put, request.method)
            assertEquals("/dav/dzhz-archive.zip", request.url.encodedPath)
            respond("", HttpStatusCode.NoContent)
        })
        assertTrue(rootClient.upload(httpsConfig.copy(remoteDir = ""), payload).isSuccess)
        assertEquals(1, rootCalls)

        val conflictClient = clientOf(MockEngine { request ->
            if (request.method.value == "PROPFIND") respond("", HttpStatusCode.NotFound)
            else respond("", HttpStatusCode.Conflict)
        })
        assertTrue(conflictClient.upload(httpsConfig, payload).isFailure)
    }

    @Test
    fun downloadStreamsWithinBoundAndRejectsOversizedOrInvalidLimits() = runTest {
        val large = ByteArray(40 * 1024) { (it % 251).toByte() }
        val streamClient = clientOf(MockEngine {
            respond(
                content = ByteReadChannel(large),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType to listOf("application/zip")),
            )
        })
        assertContentEquals(large, streamClient.download(httpsConfig, maxBytes = large.size.toLong()).getOrThrow())
        assertTrue(streamClient.download(httpsConfig, maxBytes = large.size.toLong() - 1).isFailure)

        val headerTooBig = clientOf(MockEngine {
            respond(
                content = byteArrayOf(1, 2),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentLength to listOf("100")),
            )
        })
        val headerErr = headerTooBig.download(httpsConfig, maxBytes = 10)
        assertTrue(headerErr.isFailure)
        assertTrue(headerErr.exceptionOrNull()?.message?.contains("大小上限") == true)

        assertTrue(streamClient.download(httpsConfig, maxBytes = 0).isFailure)
        assertTrue(clientOf(MockEngine { respond("", HttpStatusCode.NotFound) }).download(httpsConfig).isFailure)
    }

    @Test
    fun sanitizesSensitiveValuesInThrownErrors() = runTest {
        val token = Base64.encode("alice:$testPass".encodeToByteArray())
        val leakingClient = clientOf(MockEngine {
            throw RuntimeException("failed for $testPass; Authorization: Basic $token")
        })
        val message = leakingClient.fetchMetadata(httpsConfig).exceptionOrNull()?.message.orEmpty()
        assertFalse(testPass in message)
        assertFalse(token in message)
        assertTrue("***" in message)
        assertTrue("<redacted>" in message)
    }
}
