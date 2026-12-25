package com.xjtu.toolbox.media

import kotlin.test.Test
import kotlin.test.assertEquals

class DownloadByteRangeTest {
    @Test
    fun rangeStartsAtTheActualFileSize() {
        assertEquals(emptyMap(), DownloadByteRange.requestHeaders(0, "\"old\""))
        assertEquals(mapOf("Range" to "bytes=90-", "If-Range" to "\"old\""),
            DownloadByteRange.requestHeaders(90, "\"old\""))
        assertEquals(DownloadBodyPlan.Write(90, 150, "\"new\"", 60),
            DownloadByteRange.response(206, 90, "bytes 90-149/150", 60, "\"new\"", null))
        assertEquals(DownloadBodyPlan.Restart,
            DownloadByteRange.response(206, 90, "bytes 80-149/150", 70, null, null))
    }

    @Test
    fun malformedAndShorterPartialResponsesAreNeverJoined() {
        for ((range, length) in listOf("bytes 90-149/150" to 59L, "bytes 90-159/150" to 70L,
            "bytes 90-149/*" to 60L, "bytes 90-149/invalid" to 60L)) {
            assertEquals(DownloadBodyPlan.Restart, DownloadByteRange.response(206, 90, range, length, null, null))
        }
    }

    @Test
    fun fullResponseReplacesThePartialAndOnlyStrongValidatorsAreRetained() {
        val original = "Wed, 21 Oct 2015 07:28:00 GMT"
        assertEquals(DownloadBodyPlan.Write(0, 150, original, 150),
            DownloadByteRange.response(200, 90, null, 150, "W/\"weak\"", original))
        assertEquals(DownloadBodyPlan.Complete(90),
            DownloadByteRange.response(416, 90, "bytes */90", 0, null, null))
        assertEquals(DownloadBodyPlan.Restart,
            DownloadByteRange.response(416, 90, "bytes */91", 0, null, null))
    }
}
