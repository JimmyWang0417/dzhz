package com.xjtu.toolbox.media

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LaneStatusTest {
    @Test
    fun retriesTheFallbackAtMostOnceAndKeepsTheClockPosition() {
        val lane = TestLane()
        val status = LaneStatus("backup")
        status.prepare(lane, "primary", "video/mp4", null)
        assertTrue(status.buffering)
        status.update(lane, VideoLaneEvent.NETWORK)
        assertEquals(listOf(Source("primary", "video/mp4", null), Source("backup", null, 2000)), lane.loads)
        status.update(lane, VideoLaneEvent.UNAVAILABLE)
        assertEquals(2, lane.loads.size)
        assertEquals("视频地址失效", status.error)
        assertFalse(status.buffering)
        status.prepare(lane, "primary", "video/mp4", lane.positionMs)
        status.update(lane, VideoLaneEvent.READY)
        assertEquals(Source("primary", "video/mp4", 2000), lane.loads.last())
        assertNull(status.error)
        assertTrue(status.ready)
    }

    private data class Source(val url: String, val mime: String?, val position: Long?)

    private class TestLane : VideoLane {
        val loads = mutableListOf<Source>()
        override val positionMs = 2000L
        override val durationMs = 8000L
        override fun observe(listener: (VideoLaneEvent) -> Unit) = Unit
        override fun prepare(url: String, mimeType: String?, positionMs: Long?) {
            loads += Source(url, mimeType, positionMs)
        }
        override fun applyOutput(video: Boolean, audio: Boolean, volume: Float, focus: Boolean, play: Boolean) = Unit
        override fun speed(value: Float) = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun release() = Unit
        @Composable override fun Surface(modifier: Modifier) = Unit
    }
}
