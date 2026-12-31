package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.auth.casAesCbc128
import com.xjtu.toolbox.auth.casMd5
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.platform.secureRandomInt

/**
 * Standard cryptographic operations for `cap.crypto`.
 *
 * All operations are stateless and never expose host private keys. SHA-1 and AES-GCM (128/256)
 * are implemented in pure Kotlin so behavior is identical across JVM, Android, iOS, Desktop,
 * HarmonyOS, and Web targets.
 */
object PluginCryptoOps {
    const val GCM_IV_BYTES: Int = 12
    const val GCM_TAG_BYTES: Int = 16
    const val MAX_RANDOM_BYTES: Int = 65_536

    private const val HMAC_BLOCK_SIZE = 64
    private const val GF128_R_HIGH: Long = 0xE1L shl 56

    /** FIPS 197 forward S-box computed from GF(2^8) inverse mod 0x11b + affine transform. */
    private val AES_SBOX: IntArray = IntArray(256) { x ->
        val inv = if (x == 0) 0 else gf256Pow(x, 254)
        (inv xor rotl8(inv, 1) xor rotl8(inv, 2) xor rotl8(inv, 3) xor rotl8(inv, 4) xor 0x63) and 0xFF
    }

    /** FIPS 197 round constants Rcon[1..10] (index 0 unused). */
    private val AES_RCON: IntArray = IntArray(11).also { rcon ->
        var rc = 1
        for (i in 1..10) {
            rcon[i] = rc
            rc = xtime(rc)
        }
    }

    /** Pure-Kotlin RFC 3174 / FIPS 180-4 SHA-1 digest (20 bytes). */
    fun sha1(bytes: ByteArray): ByteArray {
        val padded = padMerkleDamgard64(bytes)
        var h0 = 0x67452301
        var h1 = 0xEFCDAB89.toInt()
        var h2 = 0x98BADCFE.toInt()
        var h3 = 0x10325476
        var h4 = 0xC3D2E1F0.toInt()
        val w = IntArray(80)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) {
                w[i] = readIntBE(padded, offset + i * 4)
            }
            for (i in 16 until 80) {
                w[i] = (w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16]).rotateLeft(1)
            }
            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            for (i in 0 until 80) {
                val f: Int
                val k: Int
                when {
                    i < 20 -> {
                        f = (b and c) xor (b.inv() and d)
                        k = 0x5A827999
                    }
                    i < 40 -> {
                        f = b xor c xor d
                        k = 0x6ED9EBA1
                    }
                    i < 60 -> {
                        f = (b and c) xor (b and d) xor (c and d)
                        k = 0x8F1BBCDC.toInt()
                    }
                    else -> {
                        f = b xor c xor d
                        k = 0xCA62C1D6.toInt()
                    }
                }
                val temp = a.rotateLeft(5) + f + e + k + w[i]
                e = d
                d = c
                c = b.rotateLeft(30)
                b = a
                a = temp
            }
            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            offset += 64
        }
        val out = ByteArray(20)
        writeIntBE(out, 0, h0)
        writeIntBE(out, 4, h1)
        writeIntBE(out, 8, h2)
        writeIntBE(out, 12, h3)
        writeIntBE(out, 16, h4)
        return out
    }

    /** SHA-256 digest (32 bytes) delegating to [casSha256]. */
    fun sha256(bytes: ByteArray): ByteArray = casSha256(bytes)

    /** MD5 digest (16 bytes) delegating to [casMd5]. */
    fun md5(bytes: ByteArray): ByteArray = casMd5(bytes)

    /** RFC 2104 HMAC-MD5 (16 bytes). */
    fun hmacMd5(key: ByteArray, data: ByteArray): ByteArray =
        hmac(key, data, HMAC_BLOCK_SIZE, ::md5)

    /** RFC 2104 HMAC-SHA256 (32 bytes). */
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        hmac(key, data, HMAC_BLOCK_SIZE, ::sha256)

    /** AES-128-CBC (PKCS5/PKCS7 padding) encryption delegating to [casAesCbc128]. */
    fun aesCbc128Encrypt(key: ByteArray, iv: ByteArray, plaintext: ByteArray): ByteArray {
        require(key.size == 16) { "AES-128 key must be 16 bytes" }
        require(iv.size == 16) { "AES-CBC IV must be 16 bytes" }
        return casAesCbc128(key, iv, plaintext, decrypt = false)
    }

    /** AES-128-CBC (PKCS5/PKCS7 padding) decryption delegating to [casAesCbc128]. */
    fun aesCbc128Decrypt(key: ByteArray, iv: ByteArray, ciphertext: ByteArray): ByteArray {
        require(key.size == 16) { "AES-128 key must be 16 bytes" }
        require(iv.size == 16) { "AES-CBC IV must be 16 bytes" }
        return casAesCbc128(key, iv, ciphertext, decrypt = true)
    }

    /**
     * Pure-Kotlin NIST SP 800-38D AES-128 / AES-256 GCM encryption.
     *
     * Returns `ciphertext || 16-byte tag`.
     */
    fun aesGcmEncrypt(
        key: ByteArray,
        iv: ByteArray,
        aad: ByteArray,
        plaintext: ByteArray,
    ): ByteArray {
        val nr = roundsForKey(key)
        require(iv.size == GCM_IV_BYTES) { "AES-GCM IV must be $GCM_IV_BYTES bytes" }
        val roundKeys = expandKey(key, nr)
        val h = encryptBlock(ByteArray(16), roundKeys, nr)
        val j0 = buildJ0(iv)
        val firstCtr = j0.copyOf().also(::inc32)
        val ciphertext = gctr(roundKeys, nr, firstCtr, plaintext)
        val s = ghash(h, aad, ciphertext)
        val tagBlock = encryptBlock(j0, roundKeys, nr)
        val out = ByteArray(ciphertext.size + GCM_TAG_BYTES)
        ciphertext.copyInto(out, destinationOffset = 0)
        for (i in 0 until GCM_TAG_BYTES) {
            out[ciphertext.size + i] = (tagBlock[i].toInt() xor s[i].toInt()).toByte()
        }
        return out
    }

    /**
     * Pure-Kotlin NIST SP 800-38D AES-128 / AES-256 GCM authenticated decryption.
     *
     * Verifies the 16-byte authentication tag in constant time before decrypting and throws
     * [IllegalArgumentException] on authentication failure or invalid parameters.
     */
    fun aesGcmDecrypt(
        key: ByteArray,
        iv: ByteArray,
        aad: ByteArray,
        ciphertextAndTag: ByteArray,
    ): ByteArray {
        val nr = roundsForKey(key)
        require(iv.size == GCM_IV_BYTES) { "AES-GCM IV must be $GCM_IV_BYTES bytes" }
        require(ciphertextAndTag.size >= GCM_TAG_BYTES) {
            "AES-GCM input must contain at least $GCM_TAG_BYTES tag bytes"
        }
        val cipherLen = ciphertextAndTag.size - GCM_TAG_BYTES
        val ciphertext = ciphertextAndTag.copyOfRange(0, cipherLen)
        val roundKeys = expandKey(key, nr)
        val h = encryptBlock(ByteArray(16), roundKeys, nr)
        val j0 = buildJ0(iv)
        val s = ghash(h, aad, ciphertext)
        val tagMask = encryptBlock(j0, roundKeys, nr)
        var diff = 0
        for (i in 0 until GCM_TAG_BYTES) {
            val expected = (tagMask[i].toInt() xor s[i].toInt()) and 0xFF
            val received = ciphertextAndTag[cipherLen + i].toInt() and 0xFF
            diff = diff or (expected xor received)
        }
        require(diff == 0) { "AES-GCM authentication failed" }
        val firstCtr = j0.copyOf().also(::inc32)
        return gctr(roundKeys, nr, firstCtr, ciphertext)
    }

    /** Generates cryptographically secure random bytes using [secureRandomInt]. */
    fun randomBytes(length: Int): ByteArray {
        require(length in 0..MAX_RANDOM_BYTES) { "length must be in 0..$MAX_RANDOM_BYTES" }
        return ByteArray(length) { secureRandomInt(256).toByte() }
    }

    private fun hmac(
        key: ByteArray,
        data: ByteArray,
        blockSize: Int,
        hash: (ByteArray) -> ByteArray,
    ): ByteArray {
        val normalized = if (key.size > blockSize) hash(key) else key
        val kPad = normalized.copyOf(blockSize)
        val innerInput = ByteArray(blockSize + data.size)
        for (i in 0 until blockSize) {
            innerInput[i] = (kPad[i].toInt() xor 0x36).toByte()
        }
        data.copyInto(innerInput, destinationOffset = blockSize)
        val innerHash = hash(innerInput)
        val outerInput = ByteArray(blockSize + innerHash.size)
        for (i in 0 until blockSize) {
            outerInput[i] = (kPad[i].toInt() xor 0x5C).toByte()
        }
        innerHash.copyInto(outerInput, destinationOffset = blockSize)
        return hash(outerInput)
    }

    private fun padMerkleDamgard64(bytes: ByteArray): ByteArray {
        val rem = (bytes.size + 1) % 64
        val zeroPad = if (rem <= 56) 56 - rem else 120 - rem
        val out = bytes.copyOf(bytes.size + 1 + zeroPad + 8)
        out[bytes.size] = 0x80.toByte()
        val bitLength = bytes.size.toLong() * 8L
        writeLongBE(out, out.size - 8, bitLength)
        return out
    }

    private fun roundsForKey(key: ByteArray): Int = when (key.size) {
        16 -> 10
        32 -> 14
        else -> throw IllegalArgumentException("AES-GCM key must be 16 or 32 bytes")
    }

    private fun expandKey(key: ByteArray, nr: Int): IntArray {
        val nk = key.size / 4
        val totalWords = 4 * (nr + 1)
        val w = IntArray(totalWords)
        for (i in 0 until nk) {
            w[i] = readIntBE(key, i * 4)
        }
        for (i in nk until totalWords) {
            var temp = w[i - 1]
            if (i % nk == 0) {
                temp = subWord(temp.rotateLeft(8)) xor (AES_RCON[i / nk] shl 24)
            } else if (nk > 6 && i % nk == 4) {
                temp = subWord(temp)
            }
            w[i] = w[i - nk] xor temp
        }
        return w
    }

    private fun subWord(word: Int): Int =
        (AES_SBOX[(word ushr 24) and 0xFF] shl 24) or
            (AES_SBOX[(word ushr 16) and 0xFF] shl 16) or
            (AES_SBOX[(word ushr 8) and 0xFF] shl 8) or
            AES_SBOX[word and 0xFF]

    private fun encryptBlock(input: ByteArray, roundKeys: IntArray, nr: Int): ByteArray {
        val state = input.copyOf(16)
        val scratch = ByteArray(16)
        addRoundKey(state, roundKeys, 0)
        for (round in 1 until nr) {
            subBytes(state)
            shiftRows(state, scratch)
            mixColumns(state, scratch)
            addRoundKey(state, roundKeys, round)
        }
        subBytes(state)
        shiftRows(state, scratch)
        addRoundKey(state, roundKeys, nr)
        return state
    }

    private fun addRoundKey(state: ByteArray, roundKeys: IntArray, round: Int) {
        val base = round * 4
        for (c in 0 until 4) {
            val word = roundKeys[base + c]
            val idx = c * 4
            state[idx] = (state[idx].toInt() xor (word ushr 24)).toByte()
            state[idx + 1] = (state[idx + 1].toInt() xor (word ushr 16)).toByte()
            state[idx + 2] = (state[idx + 2].toInt() xor (word ushr 8)).toByte()
            state[idx + 3] = (state[idx + 3].toInt() xor word).toByte()
        }
    }

    private fun subBytes(state: ByteArray) {
        for (i in 0 until 16) {
            state[i] = AES_SBOX[state[i].toInt() and 0xFF].toByte()
        }
    }

    private fun shiftRows(state: ByteArray, scratch: ByteArray) {
        // Column-major layout: index = row + 4 * col.
        // Row 0: unchanged
        scratch[0] = state[0]
        scratch[4] = state[4]
        scratch[8] = state[8]
        scratch[12] = state[12]
        // Row 1: shift left by 1
        scratch[1] = state[5]
        scratch[5] = state[9]
        scratch[9] = state[13]
        scratch[13] = state[1]
        // Row 2: shift left by 2
        scratch[2] = state[10]
        scratch[6] = state[14]
        scratch[10] = state[2]
        scratch[14] = state[6]
        // Row 3: shift left by 3
        scratch[3] = state[15]
        scratch[7] = state[3]
        scratch[11] = state[7]
        scratch[15] = state[11]
        scratch.copyInto(state)
    }

    private fun mixColumns(state: ByteArray, scratch: ByteArray) {
        for (c in 0 until 4) {
            val idx = c * 4
            val s0 = state[idx].toInt() and 0xFF
            val s1 = state[idx + 1].toInt() and 0xFF
            val s2 = state[idx + 2].toInt() and 0xFF
            val s3 = state[idx + 3].toInt() and 0xFF
            val x0 = xtime(s0)
            val x1 = xtime(s1)
            val x2 = xtime(s2)
            val x3 = xtime(s3)
            scratch[idx] = (x0 xor (x1 xor s1) xor s2 xor s3).toByte()
            scratch[idx + 1] = (s0 xor x1 xor (x2 xor s2) xor s3).toByte()
            scratch[idx + 2] = (s0 xor s1 xor x2 xor (x3 xor s3)).toByte()
            scratch[idx + 3] = ((x0 xor s0) xor s1 xor s2 xor x3).toByte()
        }
        scratch.copyInto(state)
    }

    private fun buildJ0(iv: ByteArray): ByteArray {
        val j0 = ByteArray(16)
        iv.copyInto(j0, destinationOffset = 0)
        j0[15] = 1
        return j0
    }

    private fun inc32(block: ByteArray) {
        val next = readIntBE(block, 12) + 1
        writeIntBE(block, 12, next)
    }

    private fun gctr(
        roundKeys: IntArray,
        nr: Int,
        icb: ByteArray,
        input: ByteArray,
    ): ByteArray {
        if (input.isEmpty()) return ByteArray(0)
        val cb = icb.copyOf()
        val out = ByteArray(input.size)
        var offset = 0
        while (offset < input.size) {
            val stream = encryptBlock(cb, roundKeys, nr)
            val blockLen = minOf(16, input.size - offset)
            for (i in 0 until blockLen) {
                out[offset + i] = (input[offset + i].toInt() xor stream[i].toInt()).toByte()
            }
            offset += 16
            if (offset < input.size) inc32(cb)
        }
        return out
    }

    private fun ghash(h: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        val hHi = readLongBE(h, 0)
        val hLo = readLongBE(h, 8)
        var yHi = 0L
        var yLo = 0L

        var offset = 0
        while (offset < aad.size) {
            val bHi = readPaddedLongBE(aad, offset)
            val bLo = readPaddedLongBE(aad, offset + 8)
            val (nHi, nLo) = gf128Mul(yHi xor bHi, yLo xor bLo, hHi, hLo)
            yHi = nHi
            yLo = nLo
            offset += 16
        }

        offset = 0
        while (offset < ciphertext.size) {
            val bHi = readPaddedLongBE(ciphertext, offset)
            val bLo = readPaddedLongBE(ciphertext, offset + 8)
            val (nHi, nLo) = gf128Mul(yHi xor bHi, yLo xor bLo, hHi, hLo)
            yHi = nHi
            yLo = nLo
            offset += 16
        }

        val aadBits = aad.size.toLong() * 8L
        val cipherBits = ciphertext.size.toLong() * 8L
        val (fHi, fLo) = gf128Mul(yHi xor aadBits, yLo xor cipherBits, hHi, hLo)
        return ByteArray(16).also {
            writeLongBE(it, 0, fHi)
            writeLongBE(it, 8, fLo)
        }
    }

    /** NIST SP 800-38D Algorithm 1 multiplication in GF(2^128) with MSB-first bit ordering. */
    private fun gf128Mul(xHi: Long, xLo: Long, yHi: Long, yLo: Long): Pair<Long, Long> {
        var zHi = 0L
        var zLo = 0L
        var vHi = yHi
        var vLo = yLo
        for (i in 0 until 128) {
            val bit = if (i < 64) {
                (xHi ushr 63 - i) and 1L
            } else {
                (xLo ushr 127 - i) and 1L
            }
            if (bit != 0L) {
                zHi = zHi xor vHi
                zLo = zLo xor vLo
            }
            val lsb = vLo and 1L != 0L
            vLo = (vLo ushr 1) or ((vHi and 1L) shl 63)
            vHi = vHi ushr 1
            if (lsb) {
                vHi = vHi xor GF128_R_HIGH
            }
        }
        return zHi to zLo
    }

    private fun xtime(value: Int): Int {
        val shifted = (value shl 1) and 0xFF
        return if (value and 0x80 != 0) shifted xor 0x1B else shifted
    }

    private fun gf256Mul(a: Int, b: Int): Int {
        var p = 0
        var aa = a and 0xFF
        var bb = b and 0xFF
        repeat(8) {
            if (bb and 1 != 0) p = p xor aa
            aa = xtime(aa)
            bb = bb ushr 1
        }
        return p and 0xFF
    }

    private fun gf256Pow(base: Int, exponent: Int): Int {
        var result = 1
        var b = base and 0xFF
        var e = exponent
        while (e > 0) {
            if (e and 1 != 0) result = gf256Mul(result, b)
            b = gf256Mul(b, b)
            e = e ushr 1
        }
        return result
    }

    private fun rotl8(value: Int, shift: Int): Int =
        ((value shl shift) or (value ushr 8 - shift)) and 0xFF

    private fun readIntBE(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    private fun writeIntBE(data: ByteArray, offset: Int, value: Int) {
        data[offset] = (value ushr 24).toByte()
        data[offset + 1] = (value ushr 16).toByte()
        data[offset + 2] = (value ushr 8).toByte()
        data[offset + 3] = value.toByte()
    }

    private fun readLongBE(data: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) {
            value = (value shl 8) or (data[offset + i].toLong() and 0xFFL)
        }
        return value
    }

    private fun readPaddedLongBE(data: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) {
            val idx = offset + i
            val b = if (idx < data.size) data[idx].toLong() and 0xFFL else 0L
            value = (value shl 8) or b
        }
        return value
    }

    private fun writeLongBE(data: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) {
            data[offset + i] = (value ushr 56 - i * 8).toByte()
        }
    }
}
