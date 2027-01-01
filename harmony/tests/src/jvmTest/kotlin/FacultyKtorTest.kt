package com.xjtu.toolbox.faculty

import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.*

class FacultyKtorTest {
    @Test fun publicRequestsStayOnTheTwoAnonymousHttpsOrigins() = runTest {
        var sent = 0
        val engine = MockEngine { req ->
            sent++
            assertEquals(HttpMethod.Get, req.method)
            assertNull(req.headers[HttpHeaders.Authorization])
            assertNull(req.headers[HttpHeaders.Cookie])
            when (req.url.encodedPath) {
                "/test" -> respond("检索")
                "/photo" -> {
                    assertEquals(FacultyUrls.FACULTY_HOST, req.headers["Referer"])
                    respond(byteArrayOf(0, 1, 2))
                }
                "/missing" -> respond("", HttpStatusCode.NotFound)
                "/large" -> respond(ByteArray(8 * 1024 * 1024 + 1))
                else -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.invalid/"))
            }
        }
        val transport = FacultyKtor(engine)
        try {
            val site = FacultyUrls.FACULTY_HOST
            val homepage = FacultyUrls.HOMEPAGE_HOST
            assertEquals("检索", transport.get(FacultyDirectRequest("$site/test", emptyMap())).body)
            assertContentEquals(byteArrayOf(0, 1, 2), transport.photo("$homepage/photo"))
            assertFailsWith<IOException> { transport.photo("$site/redirect") }
            assertNull(transport.photo("$site/missing"))
            assertFailsWith<IOException> { transport.photo("$site/large") }
            for (url in listOf(
                "http://gr.xjtu.edu.cn/photo", "$site.example.invalid/photo", "$site:8443/photo",
                "https://example.invalid@gr.xjtu.edu.cn/photo", "https://example.invalid/photo",
            )) {
                assertFailsWith<IllegalArgumentException> { transport.photo(url) }
            }
            for (key in listOf("Cookie", "Authorization")) {
                assertFailsWith<IllegalArgumentException> {
                    transport.get(FacultyDirectRequest("$site/test", mapOf(key to "fixture")))
                }
            }
            assertEquals(5, sent)
        } finally { transport.close(); engine.close() }
    }
}
