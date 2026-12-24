package com.xjtu.toolbox.plugin

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

internal actual fun verifyPluginEcdsa(key: ByteArray, bytes: ByteArray, signature: ByteArray): Boolean = try {
    Signature.getInstance("SHA256withECDSA").run {
        initVerify(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(key)))
        update(bytes)
        verify(signature)
    }
} catch (_: GeneralSecurityException) {
    false
}

internal actual fun pluginStreamSha256(feed: ((ByteArray, Int) -> Unit) -> Unit): ByteArray {
    val md = MessageDigest.getInstance("SHA-256")
    feed { bytes, count -> md.update(bytes, 0, count) }
    return md.digest()
}
