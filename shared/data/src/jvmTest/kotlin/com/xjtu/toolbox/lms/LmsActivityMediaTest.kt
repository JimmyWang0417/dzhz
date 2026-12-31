package com.xjtu.toolbox.lms

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LmsActivityMediaTest {
    private val lesson = LmsActivity(id = 5, type = LmsActivityType.LESSON, title = "实验")
    private val live = LmsActivity(id = 7, type = LmsActivityType.LECTURE_LIVE)
    private val video = LmsReplayVideo(id = 3, downloadUrl = "https://media.fixture.invalid/recording.mp4")

    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test
    fun lessonPreservesReplayCodePriorityAndActivityIdentity() = runBlocking {
        val cases = listOf(
            """{"replay_code":"direct","lesson_resource":{"properties":{"replay_code":"properties"}}}""" to "direct",
            """{"replay_code":"","lesson_resource":{"properties":{"replay_code":"properties"}}}""" to "properties",
            """{"data":{"external_live_detail":{"replay_id":"external"},"lesson_start":"09:00","lesson_end":"10:00"}}""" to "external",
        )
        for ((row, expected) in cases) {
            val result = withLmsActivityMedia(lesson, json(row)) { code, id ->
                assertEquals(expected, code)
                assertEquals(5, id)
                listOf(video, LmsReplayVideo(id = 4))
            }
            assertEquals(expected, result.replayCode)
            assertEquals(2, result.replayVideoCount)
            assertEquals(listOf(video.downloadUrl), result.replayDownloadUrls)
            assertEquals(lesson.title, result.title)
            if (expected == "external") {
                assertEquals("09:00", result.lessonStart)
                assertEquals("10:00", result.lessonEnd)
            }
        }
    }

    @Test
    fun inlineLiveMetadataPreservesStreamVariantsAndLongFileSizes() = runBlocking {
        val row = json("""
            {"data":{"external_live_detail":{
              "id":11,"replay_id":99,"status":"replay_unpublished","view_live":false,"view_record":true,
              "room":{"room_name":"教学楼","room_code":"A110"},"instructor_names":["教师甲",null],
              "streams":[null,{"label":"教师","src":"https://media.fixture.invalid/live.m3u8"},
                {"label":"屏幕","stream_url":"https://media.fixture.invalid/screen.m3u8","muted":true},{"src":""}],
              "replay_videos":[null,{"camera_id":12,"camera_type":"instructor","mute":1,"is_best_audio":true,
                "media_protocol":"mp4","url":"https://media.fixture.invalid/preview","size":4100000000}]
            }}}
        """.trimIndent())
        val result = withLmsActivityMedia(live, row) { _, _ -> error("Inline data should not request another token") }
        assertEquals("99", result.replayCode)
        assertEquals("A110", result.liveRoomCode)
        assertEquals(listOf("教师甲"), result.liveInstructorNames)
        assertEquals(2, result.liveStreams.size)
        assertEquals("application/x-mpegURL", result.liveStreams.first().type)
        assertTrue(result.liveStreams.last().mute)
        val inline = result.liveReplayVideos.single()
        assertEquals(12, inline.id)
        assertEquals("mp4", inline.playType)
        assertEquals(inline.playUrl, inline.downloadUrl)
        assertEquals(4_100_000_000L, inline.size)
        assertTrue(inline.mute && inline.isBestAudio)
        assertTrue(result.viewRecord)
    }

    @Test
    fun missingInlineVideosUseOriginalReplayLookupAndFailureFallback() = runBlocking {
        val row = json("""{"data":{"external_live_detail":{"replay_id":17,"replay_videos":[null,false]}}}""")
        val result = withLmsActivityMedia(live, row) { code, id ->
            assertEquals("17", code)
            assertEquals(7, id)
            listOf(video)
        }
        assertEquals(listOf(video), result.liveReplayVideos)
        val failed = withLmsActivityMedia(live, row) { _, _ -> error("Synthetic upstream failure") }
        assertTrue(failed.liveReplayVideos.isEmpty())
        assertEquals("17", failed.replayCode)
    }

    @Test
    fun unplayableInlineVideoFallsBackToReplayCodeLookup() = runBlocking {
        val row = json("""{"data":{"external_live_detail":{"replay_id":23,"replay_videos":[{"camera_id":12,"camera_type":"instructor"}]}}}""")
        val result = withLmsActivityMedia(live, row) { code, id ->
            assertEquals("23", code)
            assertEquals(7, id)
            listOf(video)
        }
        assertEquals(listOf(video), result.liveReplayVideos)

        val emptyFallback = withLmsActivityMedia(live, row) { _, _ -> emptyList() }
        assertTrue(emptyFallback.liveReplayVideos.isEmpty())
    }

    @Test
    fun replayLookupDoesNotSwallowAccountCancellation() = runBlocking {
        assertFailsWith<CancellationException> {
            withLmsActivityMedia(lesson, json("""{"replay_code":"fixture"}""")) { _, _ ->
                throw CancellationException("Synthetic account switch")
            }
        }
        Unit
    }
}
