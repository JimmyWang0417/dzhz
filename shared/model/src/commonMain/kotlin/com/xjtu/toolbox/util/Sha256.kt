package com.xjtu.toolbox.util

/**
 * 纯 Kotlin RFC 6234 SHA-256 实现（Android / JVM / WasmJs / iOS / HarmonyOS 同步通用）。
 * 每次调用使用独立的局部变量与消息调度数组，无共享可变状态。
 */
object Sha256 {
    private val INITIAL_HASH = intArrayOf(
        0x6a09e667, 0xbb67ae85.toInt(), 0x3c6ef372, 0xa54ff53a.toInt(),
        0x510e527f, 0x9b05688c.toInt(), 0x1f83d9ab, 0x5be0cd19,
    )

    private val ROUND_CONSTANTS = intArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
        0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
        0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
        0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
        0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
        0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
        0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
        0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
        0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
    )

    fun digest(bytes: ByteArray): ByteArray {
        val padded = pad(bytes)
        val state = INITIAL_HASH.copyOf()
        val w = IntArray(64)
        var offset = 0
        while (offset < padded.size) {
            compressBlock(padded, offset, state, w)
            offset += 64
        }
        return encodeBigEndian(state)
    }

    fun hex(bytes: ByteArray): String = digest(bytes).toHex()

    fun hex(text: String): String = hex(text.encodeToByteArray())

    private fun pad(bytes: ByteArray): ByteArray {
        val rem = (bytes.size + 1) % 64
        val zeroPad = if (rem <= 56) 56 - rem else 120 - rem
        val out = bytes.copyOf(bytes.size + 1 + zeroPad + 8)
        out[bytes.size] = 0x80.toByte()
        val bitLength = bytes.size.toLong() * 8L
        val lenStart = out.size - 8
        for (i in 0 until 8) {
            out[lenStart + i] = (bitLength ushr (56 - i * 8)).toByte()
        }
        return out
    }

    private fun compressBlock(data: ByteArray, offset: Int, state: IntArray, w: IntArray) {
        for (i in 0 until 16) {
            val p = offset + i * 4
            w[i] = (data[p].toInt() and 0xff shl 24) or
                (data[p + 1].toInt() and 0xff shl 16) or
                (data[p + 2].toInt() and 0xff shl 8) or
                (data[p + 3].toInt() and 0xff)
        }
        for (i in 16 until 64) {
            val w15 = w[i - 15]
            val w2 = w[i - 2]
            val s0 = w15.rotateRight(7) xor w15.rotateRight(18) xor (w15 ushr 3)
            val s1 = w2.rotateRight(17) xor w2.rotateRight(19) xor (w2 ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }
        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]
        for (i in 0 until 64) {
            val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
            val ch = (e and f) xor (e.inv() and g)
            val temp1 = h + s1 + ch + ROUND_CONSTANTS[i] + w[i]
            val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val temp2 = s0 + maj
            h = g
            g = f
            f = e
            e = d + temp1
            d = c
            c = b
            b = a
            a = temp1 + temp2
        }
        state[0] += a
        state[1] += b
        state[2] += c
        state[3] += d
        state[4] += e
        state[5] += f
        state[6] += g
        state[7] += h
    }

    private fun encodeBigEndian(words: IntArray): ByteArray {
        val out = ByteArray(words.size * 4)
        for (i in words.indices) {
            val word = words[i]
            val p = i * 4
            out[p] = (word ushr 24).toByte()
            out[p + 1] = (word ushr 16).toByte()
            out[p + 2] = (word ushr 8).toByte()
            out[p + 3] = word.toByte()
        }
        return out
    }
}
