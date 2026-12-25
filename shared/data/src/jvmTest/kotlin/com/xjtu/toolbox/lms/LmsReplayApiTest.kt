package com.xjtu.toolbox.lms

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LmsReplayApiTest {
    @Test
    fun replayCredentialsStayWithTheirActivityAndQuery() = runBlocking {
        val urls = mutableListOf<String>()
        val api = LmsReplayApi { request ->
            urls += request.url
            when (request) {
                is LmsReplayRequest.Player -> json("""{"url":"https://fixture.invalid/?token=raw%2B%26%3D#fragment"}""")
                is LmsReplayRequest.EmbeddedToken -> {
                    assertTrue(request.headers.isEmpty())
                    json("""{"data":"fixture-token"}""")
                }
                is LmsReplayRequest.Captures -> {
                    assertEquals(mapOf("Authorization" to "Bearer fixture-token"), request.headers)
                    json("""{"data":{"lesson_videos":[null,{"id":7,"mute":true,"play_url":"https://fixture.invalid/video"}]}}""")
                }
            }
        }

        val first = api.videos("sample/chapter", 123).single()
        assertEquals(7, first.id)
        assertTrue(first.mute)
        assertEquals("https://fixture.invalid/video", first.playUrl)
        assertEquals(first, api.videos("sample/chapter", 123).single())
        assertEquals(listOf(
            "$LMS_SITE_URL/api/lessons/123/player-url?from_page=course",
            "$LMS_REPLAY_ORIGIN/api/v1/auth/embed-token?token=raw%2B%26%3D",
            "$LMS_REPLAY_ORIGIN/api/embed/lesson-activities/captures/sample%2Fchapter?lesson_activity_id=123",
        ), urls)
        api.videos("sample/chapter", 124)
        assertEquals(6, urls.size)
    }

    @Test
    fun renewsOnceAndDoesNotCacheAnEmptyRecordingList() = runBlocking {
        var playerRequests = 0
        var captures = 0
        val api = LmsReplayApi { request ->
            when (request) {
                is LmsReplayRequest.Player -> json("""{"url":"https://fixture.invalid/?token=token-${++playerRequests}"}""")
                is LmsReplayRequest.EmbeddedToken -> json("""{"data":"rms-$playerRequests"}""")
                is LmsReplayRequest.Captures -> {
                    assertEquals("Bearer rms-$playerRequests", request.headers["Authorization"])
                    if (captures++ == 0) json("""{"error":{"code":401}}""") else json("""{"lesson_videos":[]}""")
                }
            }
        }
        assertEquals(emptyList(), api.videos("lesson", 5))
        assertEquals(2, playerRequests)
        assertEquals(2, captures)
        assertEquals(emptyList(), api.videos("lesson", 5))
        assertEquals(2, playerRequests)
        assertEquals(3, captures)
    }

    @Test
    fun credentialsCannotAddHeadersAndCancellationIsPropagated() = runBlocking {
        val invalid = LmsReplayApi { request ->
            check(request is LmsReplayRequest.Player)
            json("""{"url":"https://fixture.invalid/?token=invalid%0D%0Atoken"}""")
        }
        assertFailsWith<IllegalStateException> { invalid.videos("lesson", 5) }

        var requests = 0
        val cancelled = LmsReplayApi {
            requests++
            throw CancellationException("fixture cancelled")
        }
        assertFailsWith<CancellationException> { cancelled.videos("lesson", 5) }
        assertEquals(1, requests)
    }

    private fun json(value: String) = Json.parseToJsonElement(value).jsonObject
}
