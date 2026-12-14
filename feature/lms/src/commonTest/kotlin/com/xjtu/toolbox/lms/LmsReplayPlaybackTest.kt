package com.xjtu.toolbox.lms

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LmsReplayPlaybackTest {
    private val headers = mapOf("Referer" to "https://lms.xjtu.edu.cn/")
    private val instructor = LmsReplayVideo(
        label = "教师画面",
        playUrl = "https://video.example/playlist?signature=one",
        downloadUrl = "https://video.example/instructor.mp4",
        playType = "HLS",
    )
    private val screen = LmsReplayVideo(
        label = "screen",
        playUrl = "https://video.example/screen.m3u8",
    )

    @Test
    fun singlePrefersThePlayUrlAndKeepsHeadersAndHlsType() {
        val request = requireNotNull(LmsReplayPlayback.single("线性代数", instructor, headers))

        assertEquals("线性代数 - 教师画面", request.title)
        assertEquals(instructor.playUrl, request.instructorUrl)
        assertEquals("application/x-mpegURL", request.instructorMimeType)
        assertEquals(headers, request.headers)
        assertFalse(request.isLive)
        assertNull(request.encoderUrl)
        assertEquals(instructor.downloadUrl, request.instructorFallbackUrl)
    }

    @Test
    fun singleCanPlayWhenOnlyOneKindOfUrlExists() {
        val online = requireNotNull(LmsReplayPlayback.single("线性代数", screen, headers))
        assertEquals(screen.playUrl, online.encoderUrl)

        val legacy = instructor.copy(playUrl = " ", downloadUrl = " https://video.example/legacy.mp4 ")
        val fallback = requireNotNull(LmsReplayPlayback.single("线性代数", legacy, headers))
        assertEquals("https://video.example/legacy.mp4", fallback.instructorUrl)
        assertNull(fallback.instructorMimeType)
        assertNull(LmsReplayPlayback.single("线性代数", LmsReplayVideo(), headers))
    }

    @Test
    fun dualChoosesTwoDistinctPlayableCamerasAndPrefersTheScreen() {
        val unusable = LmsReplayVideo(label = "instructor")
        val duplicate = instructor.copy(label = "screen")
        val alternate = LmsReplayVideo(label = "camera", downloadUrl = "https://video.example/camera.mp4")
        val request = requireNotNull(LmsReplayPlayback.dual(
            "课堂录播", listOf(unusable, instructor, duplicate, alternate, screen), headers,
        ))

        assertEquals(instructor.playUrl, request.instructorUrl)
        assertEquals(screen.playUrl, request.encoderUrl)
        assertEquals("application/x-mpegURL", request.instructorMimeType)
        assertTrue(request.startInDual)
        assertFalse(request.isLive)
        assertNull(LmsReplayPlayback.dual("课堂回放", listOf(instructor, unusable, duplicate), headers))
        assertNull(LmsReplayPlayback.dual("课堂回放", listOf(unusable, screen), headers))
    }
}
