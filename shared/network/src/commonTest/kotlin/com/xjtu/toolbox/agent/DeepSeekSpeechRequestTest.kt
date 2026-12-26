package com.xjtu.toolbox.agent

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondRedirect
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DeepSeekSpeechRequestTest {
    @Test
    fun usesOriginalEndpointAndOneWavPart() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("https://api.deepseek.com/v1/tools/asr", request.url.toString())
            assertEquals("Bearer unit-test-key", request.headers[HttpHeaders.Authorization])
            val multipart = request.body.toByteArray().decodeToString()
            assertTrue("filename=\"speech.wav\"" in multipart, multipart)
            assertTrue(Regex("name=\"?file\"?;").containsMatchIn(multipart), multipart)
            assertTrue("audio/wav" in multipart)
            assertTrue("RIFF" in multipart)
            respond("""{"text":" 测试语音 " }""")
        }) {
            followRedirects = false
            install(HttpTimeout)
        }
        client.use {
            assertEquals("测试语音", it.requestSpeechTranscript("unit-test-key", SpeechPcm.wav(byteArrayOf(0, 0))).getOrThrow())
        }
    }

    @Test
    fun redirectDoesNotResubmitTheRecordingOrKey() = runTest {
        var sent = 0
        val client = HttpClient(MockEngine {
            sent++
            respondRedirect("https://fixture.invalid/")
        }) {
            followRedirects = false
            install(HttpTimeout)
        }
        client.use {
            assertTrue(it.requestSpeechTranscript("unit-test-key", byteArrayOf(0, 0)).isFailure)
        }
        assertEquals(1, sent)
    }
}
