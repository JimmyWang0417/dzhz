package com.xjtu.toolbox.auth

import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

internal actual fun casRsaPkcs1(spki: ByteArray, message: ByteArray): ByteArray {
    val key = try {
        KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(spki))
    } catch (_: java.security.spec.InvalidKeySpecException) {
        throw CasKeyException()
    }
    return Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
        init(Cipher.ENCRYPT_MODE, key)
        doFinal(message)
    }
}

internal actual fun casSha256(message: ByteArray): ByteArray =
    java.security.MessageDigest.getInstance("SHA-256").digest(message)

internal actual fun casMd5(message: ByteArray): ByteArray =
    java.security.MessageDigest.getInstance("MD5").digest(message)

internal actual fun casAesCbc128(key: ByteArray, iv: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray {
    require(key.size == 16 && iv.size == 16)
    return Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        val mode = if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE
        init(mode, SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        doFinal(input)
    }
}

/**
 * WebVPN 使用的手动 AES-128-CFB（segment_size=128，IV 等于密钥）。
 * 用 AES/ECB/NoPadding 逐块实现以兼容所有 Android 设备（部分设备不支持 AES/CFB/NoPadding）。
 */
internal actual fun webVpnAesCfb128(key: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray {
    require(key.size == 16)
    val ecb = Cipher.getInstance("AES/ECB/NoPadding")
    // CFB 加解密均以 ENCRYPT 模式生成密钥流。
    ecb.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
    val result = ByteArray(input.size)
    var feedback = key.copyOf()
    var offset = 0
    while (offset < input.size) {
        val stream = ecb.doFinal(feedback)
        val blockLen = minOf(16, input.size - offset)
        for (j in 0 until blockLen) {
            result[offset + j] = (input[offset + j].toInt() xor stream[j].toInt()).toByte()
        }
        // 下一轮反馈始终取密文块（解密取 input，加密取 result）。
        if (offset + 16 <= input.size) {
            val source = if (decrypt) input else result
            feedback = source.copyOfRange(offset, offset + 16)
        }
        offset += 16
    }
    return result
}
