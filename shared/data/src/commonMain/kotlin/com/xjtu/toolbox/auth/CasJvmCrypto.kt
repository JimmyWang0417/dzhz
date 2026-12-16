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
