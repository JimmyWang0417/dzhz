package com.xjtu.toolbox.agent

import kotlin.math.ln
import kotlin.math.sqrt

/** 语音输入的录音格式和时长上限，与各端怎么录音无关。服务端单段最长 120 秒，这里留点余量。 */
object SpeechPcm {
    const val SAMPLE_RATE = 16_000
    const val MAX_SECONDS = 115
    const val MAX_BYTES = SAMPLE_RATE * 2 * MAX_SECONDS

    /** 分段时平均分，免得最后剩一小截。边界落在完整的 40 毫秒帧上。 */
    fun segmentBytes(bytes: Int, maxSeconds: Int): Int {
        require(bytes in 1..MAX_BYTES && maxSeconds in 1..MAX_SECONDS)
        val limit = SAMPLE_RATE * 2 * maxSeconds
        val segments = (bytes + limit - 1) / limit
        val frame = SAMPLE_RATE * 2 / 25
        val perSegment = (bytes + segments * frame - 1) / (segments * frame)
        return perSegment * frame
    }

    /**
     * 音量，0..1：这一块 16 位样本的均方根按对数压缩（底噪约 150 为 0，大声约 6000 为 1，平常说话落在中间），
     * 再和 [previous] 做一点平滑，免得一跳一跳。
     */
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

    /** 单声道 16-bit PCM 套上 44 字节的 WAV 头。 */
    fun wav(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE, size: Int = pcm.size): ByteArray {
        require(size in 0..pcm.size)
        val audio = ByteArray(44 + size)
        fun write(offset: Int, value: Int, width: Int) {
            repeat(width) {
                val shift = 8 * it
                audio[offset + it] = (value ushr shift).toByte()
            }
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
