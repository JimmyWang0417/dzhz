package com.xjtu.toolbox.agent

import kotlin.math.ln
import kotlin.math.sqrt

/** Format and limits of the existing speech input, independent of the device recorder. */
object SpeechPcm {
    const val SAMPLE_RATE = 16_000
    const val MAX_SECONDS = 115
    const val MAX_BYTES = SAMPLE_RATE * 2 * MAX_SECONDS

    /** Divide evenly to avoid a tiny last utterance. Boundaries are complete 40 ms PCM frames. */
    fun segmentBytes(bytes: Int, maxSeconds: Int): Int {
        require(bytes in 1..MAX_BYTES && maxSeconds in 1..MAX_SECONDS)
        val limit = SAMPLE_RATE * 2 * maxSeconds
        val segments = (bytes + limit - 1) / limit
        val frame = SAMPLE_RATE * 2 / 25
        return ((bytes + segments * frame - 1) / (segments * frame)) * frame
    }

    fun level(samples: ByteArray, byteCount: Int, previous: Float): Float {
        var sum = 0.0
        for (offset in 0 until byteCount - 1 step 2) {
            val low = samples[offset].toInt() and 0xff
            val sample = ((samples[offset + 1].toInt() shl 8) or low).toShort().toDouble()
            sum += sample * sample
        }
        val rms = if (byteCount >= 2) sqrt(sum / (byteCount / 2)) else 0.0
        val target = (ln(rms.coerceAtLeast(1.0) / 150.0) / ln(40.0)).coerceIn(0.0, 1.0).toFloat()
        return previous + (target - previous) * if (target > previous) 0.6f else 0.25f
    }

    /** A 44-byte WAV header for mono, 16-bit little-endian PCM. */
    fun wav(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE, size: Int = pcm.size): ByteArray {
        require(size in 0..pcm.size)
        val audio = ByteArray(44 + size)
        fun write(offset: Int, value: Int, width: Int) {
            repeat(width) { audio[offset + it] = (value ushr (8 * it)).toByte() }
        }

        "RIFF".encodeToByteArray().copyInto(audio)
        write(4, 36 + size, 4)
        "WAVEfmt ".encodeToByteArray().copyInto(audio, destinationOffset = 8)
        write(16, 16, 4)
        write(20, 1, 2)
        write(22, 1, 2)
        write(24, sampleRate, 4)
        write(28, sampleRate * 2, 4)
        write(32, 2, 2)
        write(34, 16, 2)
        "data".encodeToByteArray().copyInto(audio, destinationOffset = 36)
        write(40, size, 4)
        return pcm.copyInto(audio, destinationOffset = 44, endIndex = size)
    }
}
