package com.xjtu.toolbox.zyxf

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlin.test.*

class ZyxfTransferTest {
    private val link = "https://dl.zyxf.top/tmp/f?signature=fixture%2Bvalue"
    private fun metadata(n: Int, url: String = link) =
        """{"url":"$url","size":$n,"name":"讲义","ext":"pdf","mime_type":"application/pdf"}"""

    private suspend fun runFixture(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        test: suspend (ZyxfTransfer) -> Unit,
    ) {
        val client = HttpClient(MockEngine { req ->
            assertNull(req.headers[HttpHeaders.Cookie])
            assertNull(req.headers[HttpHeaders.Authorization])
            handler(req)
        }) {
            install(HttpTimeout)
            followRedirects = false
        }
        try { test(ZyxfTransfer(client)) } finally { client.close() }
    }

    @Test fun catalogMatchesApkRequestsAndTimestamps() = runBlocking {
        runFixture({ request ->
            assertEquals("https://zyxf.top/", request.headers["Referer"])
            assertEquals("application/json", request.headers[HttpHeaders.Accept])
            when (request.url.toString()) {
                "https://zyxf.top/api/folders/42/contents?sort=created_at&order=desc",
                "https://zyxf.top/api/search?q=A+%2B+B" ->
                    respond("""{"folders":[{"id":1,"created_at":1700000000}],"files":[{"id":2,"name":"讲义","ext":".PDF","created_at":1700000000000}],"truncated":true}""")
                else -> respond("""{"error":"暂不可用"}""", HttpStatusCode.TooManyRequests)
            }
        }) { transport ->
            val search = transport.fetch(ZyxfApi.searchQuery(" A + B "))
            assertTrue(search.truncated)
            assertEquals(listOf(1, 2), search.entries.map { it.id })
            assertTrue(search.entries.all { it.createdAt == 1700000000000L })
            assertEquals("pdf", search.entries.last().extNormalized)
            assertEquals(search.entries, transport.fetch(ZyxfApi.folderQuery(42, ZyxfApi.Sort.TIME, true)))
            val error = assertFailsWith<ZyxfApi.ServerError> { transport.fetch(ZyxfApi.searchQuery("bad")) }
            assertEquals("暂不可用", error.message)
        }
    }

    @Test fun validatedChunksAboveTheNormalResponseLimitReachTheWriterWithoutASignedUrl() = runBlocking {
        val data = ByteArray(8 * 1024 * 1024 + 1) { (it % 251).toByte() }
        runFixture({ request ->
            when (request.url.toString()) {
                "https://zyxf.top/api/files/9/url?download=1" -> respond(metadata(data.size))
                link -> respond(data)
                else -> error("unexpected request")
            }
        }) { transport ->
            var offset = 0
            val file = transport.download(9) { chunk ->
                assertTrue(chunk.size in 1..65536)
                assertContentEquals(data.copyOfRange(offset, offset + chunk.size), chunk)
                offset += chunk.size
            }
            assertEquals(data.size, offset)
            assertEquals(ZyxfTransfer.FileMetadata("讲义.pdf", "application/pdf", data.size.toLong(), 9), file)
        }
    }

    @Test fun sanitizeSuggestedNameBeforeCallingThePicker() = runBlocking {
        runFixture({ request ->
            if (request.url.host == "zyxf.top") respond(metadata(2).replace("讲义", " 2023/24:讲义? "))
            else respond("ok")
        }) { transport ->
            assertEquals("2023_24_讲义_.pdf", transport.download(9) {}.name)
        }
    }

    @Test fun noHandoffForUntrustedRedirectHtmlOrWrongSize() = runBlocking {
        for (problem in listOf("host", "redirect", "short", "long", "html", "io", "cancel")) {
            val text = if (problem == "html") "<html>test</html>" else "ok"
            val size = when (problem) { "short" -> 3; "long" -> 1; else -> text.length }
            val requested = mutableListOf<String>()
            runFixture({ request ->
                requested += request.url.host
                when (request.url.host) {
                    "zyxf.top" -> respond(metadata(size, if (problem == "host") "https://dl.zyxf.top.evil.invalid/a" else link))
                    "dl.zyxf.top" -> if (problem == "redirect") respondRedirect("https://example.invalid/") else respond(text)
                    else -> error("external access")
                }
            }) { transport ->
                val failure = assertFails {
                    transport.download(1) {
                        if (problem == "io") throw kotlinx.io.IOException("full")
                        if (problem == "cancel") throw CancellationException("cancel")
                    }
                }
                val expected = if (problem == "host") listOf("zyxf.top") else listOf("zyxf.top", "dl.zyxf.top")
                assertEquals(expected, requested)
                if (problem == "cancel") assertIs<CancellationException>(failure)
                if (problem == "io") assertIs<kotlinx.io.IOException>(failure)
            }
        }
    }
}
