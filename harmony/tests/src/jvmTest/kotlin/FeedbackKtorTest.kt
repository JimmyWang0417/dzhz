package com.xjtu.toolbox.feedback

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class FeedbackKtorTest {
    private suspend fun withClient(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
        check: suspend () -> Unit,
    ) {
        val engine = MockEngine { request ->
            assertEquals(URLProtocol.HTTPS, request.url.protocol)
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers[HttpHeaders.Authorization])
            handler(request)
        }
        val client = HttpClient(engine) { followRedirects = false }
        try {
            publicFeedbackClient = client
            FeedbackApi.config = FeedbackApi.Config(versionLabel = "fixture", deviceLabel = "", osLabel = "")
            check()
        } finally {
            publicFeedbackClient = null
            FeedbackApi.config = null
            client.close()
            engine.close()
        }
    }

    @Test fun diagnosticsAreScopedToOneExplicitPreviewOrSubmission() = runTest {
        val bodies = mutableListOf<JsonObject>()
        var reads = 0
        val diagnostics = FeedbackDeviceDiagnostics("fixture") {
            reads++
            FeedbackDeviceInfo("TEST MODEL", "TEST OS")
        }
        withClient({ request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/feedback/submit", request.url.encodedPath)
            bodies += Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            respond("{}")
        }) {
            assertNull(diagnostics.preview(false))
            assertEquals(0, reads)
            val preview = assertNotNull(diagnostics.preview(true))
            assertContains(preview, "TEST MODEL")
            assertContains(preview, "TEST OS")
            AppFeedbackSource.submitForm("T0", "有bug", diagnostics.prepare("first", false), "anon")
            assertEquals(1, reads)
            AppFeedbackSource.submitForm("T1", "有bug", diagnostics.prepare("second", true), "anon")
            AppFeedbackSource.submitForm("T2", "其他", diagnostics.prepare("third", false), "anon")
            AppFeedbackSource.submit("T3", "版本评价", "fourth", "", "anon")
            assertEquals(2, reads)
        }
        assertEquals(4, bodies.size)
        assertEquals("second\n\n———— 诊断信息 ————\n应用版本 fixture\n机型 TEST MODEL\n系统版本 TEST OS",
            bodies[1]["content"]?.jsonPrimitive?.content)
        assertEquals("TEST MODEL", bodies[1]["device"]?.jsonPrimitive?.content)
        assertEquals("TEST OS", bodies[1]["system"]?.jsonPrimitive?.content)
        for (index in listOf(0, 2, 3)) {
            assertFalse("device" in bodies[index] || "system" in bodies[index])
            assertFalse("TEST" in bodies[index].toString())
        }
    }

    @Test fun failedReadDoesNotAttachOtherMetadata() = runTest {
        val diagnostics = FeedbackDeviceDiagnostics("fixture") { error("unavailable") }
        withClient({ request ->
            val data = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
            assertEquals(setOf("ticket", "category", "content", "contact", "anonId", "version"), data.keys)
            respond("{}")
        }) {
            FeedbackApi.config = FeedbackApi.Config(versionLabel = "fixture", deviceLabel = "stale", osLabel = "stale")
            AppFeedbackSource.submitForm("T0", "其他", diagnostics.prepare("plain text", true), "anon")
        }
    }

    @Test fun redirectsNeverReplayFeedbackOrVotes() = runTest {
        var sent = 0
        withClient({ request ->
            sent++
            assertEquals("api.dzhz.top", request.url.host)
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://example.invalid/"))
        }) {
            assertFailsWith<IllegalStateException> { AppFeedbackSource.submit("T0", "其他", "plain", "", "anon") }
            assertFailsWith<IllegalStateException> { FeedbackApi.vote("p", listOf("A"), "anon") }
            assertEquals(2, sent)
        }
    }

    @Test fun publicQuestionsFallBackToTheSharedAnnouncementFile() = runTest {
        val paths = mutableListOf<String>()
        withClient({ request ->
            paths += request.url.encodedPath
            when (request.url.host) {
                "api.dzhz.top" -> respond("{}", HttpStatusCode.ServiceUnavailable)
                "raw.githubusercontent.com" -> respond("""{"items":[{"q":"question","a":"answer"}]}""")
                else -> error("unexpected origin")
            }
        }) {
            assertEquals("answer", AppFeedbackSource.publicQa().single().answer)
            assertEquals(listOf("/feedback/public-qa", "/xjtu-dzhz/dzhz/announce/feedback-qa.json"), paths)
        }
    }

    @Test fun batchesAndVoteResultsKeepTheirOriginalEncoding() = runTest {
        var batches = 0
        withClient({ request ->
            when (request.url.encodedPath) {
                "/feedback/replies" -> {
                    batches++
                    assertTrue(request.url.parameters["tickets"]!!.split(',').size <= 20)
                    respond("""{"replies":[{"ticket":"T1","text":"answer","time":"now"}]}""")
                }
                "/feedback/polls/results" -> {
                    assertEquals("a+b c", request.url.parameters["ids"])
                    respond("""{"polls":{"a+b c":{"voters":3,"counts":{"A":2}}}}""")
                }
                else -> error("unexpected endpoint")
            }
        }) {
            assertEquals("answer", AppFeedbackSource.replies((1..21).map { "t$it" })["T1"]?.text)
            assertEquals(2, batches)
            assertEquals(2, FeedbackApi.pollResults(listOf("a+b c")).getValue("a+b c").counts["A"])
        }
    }
}
