package com.xjtu.toolbox.core.net.webdav

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** 真 Socket + OkHttp 引擎回环测试，验证自定义 WebDAV 方法 PROPFIND/MKCOL/HEAD/PUT/GET 与防重定向。 */
class WebDavLoopbackJvmTest {
    private val user = "alice"
    private val pass = "test-dav-pass-123"
    private val lastModified = "Wed, 24 Dec 2026 10:00:00 GMT"
    private val expectedAuth = "Basic " + Base64.getEncoder().encodeToString("$user:$pass".toByteArray())

    private fun withServer(block: (baseUrl: String, requests: MutableList<String>) -> Unit) {
        val dirs = ConcurrentHashMap.newKeySet<String>().apply { add("/dav/") }
        val files = ConcurrentHashMap<String, ByteArray>()
        val etags = ConcurrentHashMap<String, String>()
        val requests = CopyOnWriteArrayList<String>()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        val port = server.address.port
        server.createContext("/") { exchange ->
            handleExchange(exchange, port, dirs, files, etags, requests)
        }
        server.start()
        try {
            block("http://127.0.0.1:$port", requests)
        } finally {
            server.stop(0)
        }
    }

    private fun handleExchange(
        exchange: HttpExchange,
        port: Int,
        dirs: MutableSet<String>,
        files: MutableMap<String, ByteArray>,
        etags: MutableMap<String, String>,
        requests: MutableList<String>,
    ) {
        val method = exchange.requestMethod
        val path = exchange.requestURI.path
        requests += "$method $path"

        if (path.startsWith("/redirect")) {
            exchange.responseHeaders.set("Location", "http://127.0.0.1:$port/dav/target")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
            return
        }
        if (exchange.requestHeaders.getFirst("Authorization") != expectedAuth) {
            exchange.sendResponseHeaders(401, -1)
            exchange.close()
            return
        }
        when (method) {
            "PROPFIND" -> handlePropfind(exchange, path, dirs)
            "MKCOL" -> {
                val status = if (dirs.add(path)) 201 else 405
                exchange.sendResponseHeaders(status, -1)
                exchange.close()
            }
            "PUT" -> {
                val body = exchange.requestBody.readBytes()
                files[path] = body
                val tag = "\"v${body.size}\""
                etags[path] = tag
                exchange.responseHeaders.set("ETag", tag)
                exchange.responseHeaders.set("Last-Modified", lastModified)
                exchange.sendResponseHeaders(201, -1)
                exchange.close()
            }
            "HEAD" -> handleHead(exchange, path, files, etags)
            "GET" -> handleGet(exchange, path, files)
            else -> {
                exchange.sendResponseHeaders(405, -1)
                exchange.close()
            }
        }
    }

    private fun handlePropfind(exchange: HttpExchange, path: String, dirs: Set<String>) {
        if (path !in dirs) {
            exchange.sendResponseHeaders(404, -1)
        } else {
            val xml = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>$path</d:href></d:response></d:multistatus>"""
                .toByteArray()
            exchange.responseHeaders.set("Content-Type", "application/xml; charset=utf-8")
            exchange.sendResponseHeaders(207, xml.size.toLong())
            exchange.responseBody.write(xml)
        }
        exchange.close()
    }

    private fun handleHead(
        exchange: HttpExchange,
        path: String,
        files: Map<String, ByteArray>,
        etags: Map<String, String>,
    ) {
        val body = files[path]
        if (body == null) {
            exchange.sendResponseHeaders(404, -1)
        } else {
            exchange.responseHeaders.set("Content-Type", "application/zip")
            exchange.responseHeaders.set("Content-Length", body.size.toString())
            exchange.responseHeaders.set("ETag", etags[path] ?: "\"v0\"")
            exchange.responseHeaders.set("Last-Modified", lastModified)
            exchange.sendResponseHeaders(200, -1)
        }
        exchange.close()
    }

    private fun handleGet(exchange: HttpExchange, path: String, files: Map<String, ByteArray>) {
        val body = files[path]
        if (body == null) {
            exchange.sendResponseHeaders(404, -1)
        } else {
            exchange.responseHeaders.set("Content-Type", "application/zip")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.write(body)
        }
        exchange.close()
    }

    @Test
    fun roundTripsCustomWebDavMethodsOverRealSocket() = withServer { baseUrl, requests ->
        runBlocking {
            val client = WebDavClient()
            val config = WebDavConfig(
                serverUrl = "$baseUrl/dav",
                remoteDir = "dzhz/nested",
                username = user,
                password = pass,
                fileName = "dzhz-archive.zip",
            )
            val payload = ByteArray(24 * 1024) { (it % 251).toByte() }

            val initial = client.testConnection(config).getOrThrow()
            assertFalse(initial.exists)
            assertFalse(initial.dirExists)

            val uploaded = client.upload(config, payload).getOrThrow()
            assertTrue(uploaded.exists)
            assertEquals(payload.size.toLong(), uploaded.sizeBytes)

            val fetched = client.fetchMetadata(config).getOrThrow()
            assertTrue(fetched.exists)
            assertEquals(payload.size.toLong(), fetched.sizeBytes)
            assertEquals(lastModified, fetched.lastModified)
            assertEquals("\"v${payload.size}\"", fetched.etag)

            val probed = client.testConnection(config).getOrThrow()
            assertTrue(probed.exists)
            assertTrue(probed.dirExists)
            assertEquals(payload.size.toLong(), probed.sizeBytes)

            val downloaded = client.download(config).getOrThrow()
            assertContentEquals(payload, downloaded)

            val mkcolBeforeSecond = requests.count { it.startsWith("MKCOL ") }
            val overwritten = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
            assertTrue(client.upload(config, overwritten).isSuccess)
            assertEquals(mkcolBeforeSecond, requests.count { it.startsWith("MKCOL ") })
            assertContentEquals(overwritten, client.download(config).getOrThrow())

            assertTrue("PROPFIND /dav/dzhz/nested/" in requests)
            assertTrue("PROPFIND /dav/" in requests)
            assertTrue("MKCOL /dav/dzhz/" in requests)
            assertTrue("MKCOL /dav/dzhz/nested/" in requests)
            assertTrue("PUT /dav/dzhz/nested/dzhz-archive.zip" in requests)
            assertTrue("HEAD /dav/dzhz/nested/dzhz-archive.zip" in requests)
            assertTrue("GET /dav/dzhz/nested/dzhz-archive.zip" in requests)
        }
    }

    @Test
    fun realOkHttpClientDoesNotFollowRedirects() = withServer { baseUrl, requests ->
        runBlocking {
            val client = WebDavClient()
            val config = WebDavConfig(
                serverUrl = "$baseUrl/redirect",
                remoteDir = "",
                username = user,
                password = pass,
            )
            val result = client.testConnection(config)
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message?.contains("服务端返回重定向，已拦截以防凭据泄露") == true)
            assertEquals(listOf("PROPFIND /redirect/"), requests)
        }
    }
}
