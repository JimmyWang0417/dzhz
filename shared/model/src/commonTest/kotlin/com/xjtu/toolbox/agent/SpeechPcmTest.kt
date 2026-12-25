package com.xjtu.toolbox.agent

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class SpeechPcmTest {
    @Test
    fun wavKeepsLittleEndianMonoHeaderAndSampleBytes() {
        val samples = byteArrayOf(1, 0, 0, -128)
        val original = (
            "524946462800000057415645666d74201000000001000100803e0000007d000002001000" +
                "646174610400000001000080"
        ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertContentEquals(original, SpeechPcm.wav(samples))
    }

    @Test
    fun speechLevelKeepsOriginalAttackAndDecay() {
        assertEquals(0.6f, SpeechPcm.level(byteArrayOf(0, -128), 2, 0f))
        assertEquals(0.375f, SpeechPcm.level(byteArrayOf(0, 0), 2, 0.5f))
        assertEquals(0.375f, SpeechPcm.level(byteArrayOf(-1), 1, 0.5f))
    }
}
