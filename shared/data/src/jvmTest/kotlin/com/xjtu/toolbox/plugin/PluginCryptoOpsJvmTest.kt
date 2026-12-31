package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.util.toHex
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

class PluginCryptoOpsJvmTest {
    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    private fun jcaAesGcmEncrypt(key: ByteArray, iv: ByteArray, aad: ByteArray, pt: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            if (aad.isNotEmpty()) updateAAD(aad)
            doFinal(pt)
        }

    @Test fun sha1MatchesRfc3174VectorsAndJca() {
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", PluginCryptoOps.sha1(ByteArray(0)).toHex())
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", PluginCryptoOps.sha1("abc".encodeToByteArray()).toHex())
        assertEquals(
            "84983e441c3bd26ebaae4aa1f95129e5e54670f1",
            PluginCryptoOps.sha1("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()).toHex(),
        )
        for (len in listOf(55, 56, 63, 64, 65, 119, 120, 128, 1000)) {
            val sample = ByteArray(len) { (it * 31 + 7).toByte() }
            val expected = MessageDigest.getInstance("SHA-1").digest(sample)
            assertContentEquals(expected, PluginCryptoOps.sha1(sample), "SHA-1 mismatch at len=$len")
        }
    }

    @Test fun hmacMd5MatchesRfc2202Vectors() {
        // Test case 1
        assertEquals(
            "9294727a3638bb1c13f48ef8158bfc9d",
            PluginCryptoOps.hmacMd5(ByteArray(16) { 0x0b }, "Hi There".encodeToByteArray()).toHex(),
        )
        // Test case 2
        assertEquals(
            "750c783e6ab0b503eaa86e310a5db738",
            PluginCryptoOps.hmacMd5("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray()).toHex(),
        )
        // Test case 3
        assertEquals(
            "56be34521d144c88dbb8c733f0e8b3f6",
            PluginCryptoOps.hmacMd5(ByteArray(16) { 0xaa.toByte() }, ByteArray(50) { 0xdd.toByte() }).toHex(),
        )
        // Test case 6 (key longer than block size 64)
        assertEquals(
            "6b1ab7fe4bd7bf8f0b62e6ce61b9d0cd",
            PluginCryptoOps.hmacMd5(
                ByteArray(80) { 0xaa.toByte() },
                "Test Using Larger Than Block-Size Key - Hash Key First".encodeToByteArray(),
            ).toHex(),
        )
    }

    @Test fun hmacSha256MatchesRfc4231VectorsAndJca() {
        // Test case 1
        assertEquals(
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7",
            PluginCryptoOps.hmacSha256(ByteArray(20) { 0x0b }, "Hi There".encodeToByteArray()).toHex(),
        )
        // Test case 2
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            PluginCryptoOps.hmacSha256("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray()).toHex(),
        )
        // Test case 6 (key longer than block size 64)
        val longKey = ByteArray(131) { 0xaa.toByte() }
        val msg = "Test Using Larger Than Block-Size Key - Hash Key First".encodeToByteArray()
        assertEquals(
            "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54",
            PluginCryptoOps.hmacSha256(longKey, msg).toHex(),
        )
        val jca = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(longKey, "HmacSHA256"))
            doFinal(msg)
        }
        assertContentEquals(jca, PluginCryptoOps.hmacSha256(longKey, msg))
    }

    @Test fun aesCbc128MatchesJcaAndValidatesLengths() {
        val key = hex("2b7e151628aed2a6abf7158809cf4f3c")
        val iv = hex("000102030405060708090a0b0c0d0e0f")
        val pt = "hello plugin crypto!".encodeToByteArray()
        val ct = PluginCryptoOps.aesCbc128Encrypt(key, iv, pt)
        val jcaCt = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            doFinal(pt)
        }
        assertContentEquals(jcaCt, ct)
        assertContentEquals(pt, PluginCryptoOps.aesCbc128Decrypt(key, iv, ct))
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.aesCbc128Encrypt(ByteArray(15), iv, pt) }
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.aesCbc128Encrypt(key, ByteArray(12), pt) }
    }

    @Test fun aesGcm128And256MatchNistVectorsAndJcaAcrossBoundaries() {
        // NIST SP 800-38D / McGrew-Viega Test Case 1 (AES-128, empty PT and AAD)
        assertEquals(
            "58e2fccefa7e3061367f1d57a4e7455a",
            PluginCryptoOps.aesGcmEncrypt(ByteArray(16), ByteArray(12), ByteArray(0), ByteArray(0)).toHex(),
        )
        // Test Case 2 (AES-128, 16-byte zero PT, empty AAD)
        assertEquals(
            "0388dace60b6a392f328c2b971b2fe78ab6e47d42cec13bdf53a67b21257bddf",
            PluginCryptoOps.aesGcmEncrypt(ByteArray(16), ByteArray(12), ByteArray(0), ByteArray(16)).toHex(),
        )
        // Test Case 13 (AES-256, empty PT and AAD)
        assertEquals(
            "530f8afbc74536b9a963b4f1c4cb738b",
            PluginCryptoOps.aesGcmEncrypt(ByteArray(32), ByteArray(12), ByteArray(0), ByteArray(0)).toHex(),
        )

        val rng = Random(42)
        for (keySize in listOf(16, 32)) {
            for (ptLen in listOf(0, 1, 15, 16, 17, 60, 100)) {
                for (aadLen in listOf(0, 1, 13, 16, 20, 33)) {
                    val key = rng.nextBytes(keySize)
                    val iv = rng.nextBytes(12)
                    val aad = rng.nextBytes(aadLen)
                    val pt = rng.nextBytes(ptLen)

                    val expected = jcaAesGcmEncrypt(key, iv, aad, pt)
                    val actual = PluginCryptoOps.aesGcmEncrypt(key, iv, aad, pt)
                    assertContentEquals(expected, actual, "GCM encrypt mismatch key=$keySize pt=$ptLen aad=$aadLen")
                    assertContentEquals(pt, PluginCryptoOps.aesGcmDecrypt(key, iv, aad, actual))
                }
            }
        }
    }

    @Test fun aesGcmRejectsTamperingAndInvalidInputs() {
        val key = hex("feffe9928665731c6d6a8f9467308308")
        val iv = hex("cafebabefacedbaddecaf888")
        val aad = "header-aad".encodeToByteArray()
        val pt = "sensitive payload".encodeToByteArray()
        val ct = PluginCryptoOps.aesGcmEncrypt(key, iv, aad, pt)

        // Flip ciphertext bit
        val badCt = ct.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.aesGcmDecrypt(key, iv, aad, badCt) }

        // Flip tag bit
        val badTag = ct.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte() }
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.aesGcmDecrypt(key, iv, aad, badTag) }

        // Flip AAD
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.aesGcmDecrypt(key, iv, "wrong-aad".encodeToByteArray(), ct) }

        // Flip IV
        val badIv = iv.copyOf().also { it[11] = (it[11].toInt() xor 1).toByte() }
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.aesGcmDecrypt(key, badIv, aad, ct) }

        // Invalid key/iv/tag lengths
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.aesGcmEncrypt(ByteArray(24), iv, aad, pt) }
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.aesGcmEncrypt(key, ByteArray(16), aad, pt) }
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.aesGcmDecrypt(key, iv, aad, ByteArray(15)) }
    }

    @Test fun randomBytesEnforcesBounds() {
        assertEquals(0, PluginCryptoOps.randomBytes(0).size)
        val a = PluginCryptoOps.randomBytes(32)
        val b = PluginCryptoOps.randomBytes(32)
        assertEquals(32, a.size)
        assertNotEquals(a.toHex(), b.toHex())
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.randomBytes(-1) }
        assertFailsWith<IllegalArgumentException> { PluginCryptoOps.randomBytes(PluginCryptoOps.MAX_RANDOM_BYTES + 1) }
    }
}
