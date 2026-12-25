package com.xjtu.toolbox.bulletin

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class BulletinFileRequestTest {
    @Test
    fun usesPublicAnnounceFilesAndOnlyTheirHeaders() {
        val base = "https://raw.githubusercontent.com/xjtu-dzhz/dzhz/announce/"
        val files = listOf(
            BulletinFileRequest.BULLETIN_FILE to "bulletin.json",
            "feedback-qa.json" to "feedback-qa.json",
        )
        for ((name, path) in files) {
            val request = BulletinFileRequest(name, "6.6.6-beta.4") { message, _ -> error(message) }
            val file = request.fetch { sent ->
                assertEquals(base + path, sent.url)
                assertEquals(
                    mapOf("Accept" to "application/json", "User-Agent" to "XJTUToolBox/6.6.6-beta.4"),
                    sent.headers,
                )
                sent.readResponse(200) { " \n [] \t" }
            }
            assertEquals("[]", file?.json)
        }
    }

    @Test
    fun preservesTheJvmPrefixCheckAndSuccessfulEmptyResponse() {
        val warnings = mutableListOf<String>()
        val request = BulletinFileRequest("bulletin.json", "test") { message, _ -> warnings += message }
        assertEquals("{", request.fetch { it.readResponse(299) { " { " } }?.json)
        for (body in listOf("", " \n\t", "<html>offline</html>", "null")) {
            assertNull(assertNotNull(request.fetch { it.readResponse(200) { body } }).json)
        }
        assertEquals(List(4) { "bulletin fetch ${request.url} returned non-JSON" }, warnings)
    }

    @Test
    fun skipsFailedStatusBodiesAndAllowsTheTransportToDeclineABody() {
        val warnings = mutableListOf<String>()
        val request = BulletinFileRequest("bulletin.json", "test") { message, _ -> warnings += message }
        for (status in listOf(199, 300, 404, 503)) {
            assertNull(request.fetch { it.readResponse(status) { error("body must not be read") } })
        }
        assertNull(request.fetch { it.readResponse(200) { null } })
        assertEquals(listOf(199, 300, 404, 503).map { "bulletin fetch ${request.url} -> $it" }, warnings)
    }

    @Test
    fun reportsTransportAndReadFailuresButPropagatesCancellation() = runBlocking {
        val warnings = mutableListOf<Pair<String, Exception?>>()
        val request = BulletinFileRequest("bulletin.json", "test") { message, error ->
            warnings += message to error
        }
        val transportFailure = IllegalStateException("offline")
        val readFailure = IllegalStateException("read failed")
        assertNull(request.fetch { throw transportFailure })
        assertNull(request.fetch {
            it.readResponse(200) {
                yield()
                throw readFailure
            }
        })
        val cancelled = CancellationException("cancelled")
        val thrown = assertFailsWith<CancellationException> {
            request.fetch {
                it.readResponse(200) {
                    yield()
                    throw cancelled
                }
            }
        }
        assertSame(cancelled, thrown)
        assertEquals(
            listOf<Pair<String, Exception?>>(
                "bulletin fetch ${request.url} failed" to transportFailure,
                "bulletin fetch ${request.url} failed" to readFailure,
            ),
            warnings,
        )
    }
}
