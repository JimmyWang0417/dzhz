package com.xjtu.toolbox.auth

import javax.crypto.Cipher
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec

internal fun casRsaPkcs1(spki: ByteArray, message: ByteArray): ByteArray {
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

internal fun casSha256(message: ByteArray): ByteArray =
    java.security.MessageDigest.getInstance("SHA-256").digest(message)

internal fun casMd5(message: ByteArray): ByteArray =
    java.security.MessageDigest.getInstance("MD5").digest(message)

internal fun casAesCbc128(key: ByteArray, iv: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray {
    require(key.size == 16 && iv.size == 16)
    return Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        val mode = if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE
        init(mode, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        doFinal(input)
    }
}
