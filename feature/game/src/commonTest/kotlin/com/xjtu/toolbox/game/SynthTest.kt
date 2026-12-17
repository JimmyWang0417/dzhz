package com.xjtu.toolbox.game

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SynthTest {
    @Test
    fun everySfxIsCleanAndClickFree() {
        for (sfx in Sfx.entries) {
            val x = Synth.make(sfx)
            assertTrue(x.size > 400, "$sfx 太短")
            assertTrue(x.all { it.isFinite() }, "$sfx 有非有限样本")
            val peak = x.maxOf { abs(it) }
            assertTrue(peak in 0.3f..0.95f, "$sfx 峰值 $peak")
            // 首尾不为零就会「啪」一声
            assertTrue(abs(x.first()) < 0.01f && abs(x.last()) < 0.01f, "$sfx 首尾未归零")
        }
    }

    @Test
    fun wavHasValidHeaderAndScalesVolume() {
        val x = floatArrayOf(0f, 0.5f, -0.5f, 1f)
        val wav = Synth.wav(x)
        assertEquals(44 + x.size * 2, wav.size)
        assertEquals("RIFF", wav.decodeToString(0, 4))
        assertEquals("WAVE", wav.decodeToString(8, 12))
        assertEquals(x.size * 2, (wav[40].toInt() and 0xFF) or ((wav[41].toInt() and 0xFF) shl 8))
        val half = Synth.pcm16(x, 0.5f)
        // 1.0 × 0.5 → 16383
        assertEquals(16383, (half[6].toInt() and 0xFF) or (half[7].toInt() shl 8))
    }

    @Test
    fun pitchUsesTheSameLinearResamplingForDesktopAndOhos() {
        val sample = floatArrayOf(0f, 1f, 0f, -1f)
        assertTrue(resample(sample, 1f) === sample)
        assertTrue(resample(sample, 0.5f).contentEquals(floatArrayOf(0f, 0.5f, 1f, 0.5f, 0f, -0.5f, -1f, -1f)))
        assertTrue(resample(sample, 2f).contentEquals(floatArrayOf(0f, 0f)))
        for (step in 0..7) {
            val rate = GameSound.scale(step)
            val pcm = Synth.pcm16(resample(sample, rate), 0f)
            assertEquals(2 * (sample.size / rate).toInt(), pcm.size)
            assertTrue(pcm.all { it == 0.toByte() })
        }
    }
}
