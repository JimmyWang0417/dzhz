package com.xjtu.toolbox.auth

import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException

/** The same request is encoded by OkHttp on JVM or Ktor on Native. A null body means GET. */
internal class CasRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val form: List<Pair<String, String>>? = null,
    val json: String? = null,
    val transcriptPdf: Boolean = false,
) {
    companion object {
        val AJAX_HEADER = "X-Requested-With" to "XMLHttpRequest"
        fun isAjaxHeader(name: String, value: String) =
            name.equals(AJAX_HEADER.first, ignoreCase = true) && value == AJAX_HEADER.second
    }

    init {
        require(form == null || json == null)
        require(!transcriptPdf || (form == null && json == null))
    }
}

// The shared screen retains the complete PDF in memory until the user exports it.
internal const val TRANSCRIPT_PDF_LIMIT = 32L * 1024 * 1024

internal fun ByteArray.hasPdfHeader() = size >= 5 && decodeToString(endIndex = 5) == "%PDF-"

internal class CasKeyException : IllegalArgumentException("统一认证公钥无效")

/** Convert an RSA public key from PKCS#1 to SubjectPublicKeyInfo. No private keys are accepted. */
private fun spki(der: ByteArray): ByteArray {
    if (der.size !in 16..8192 || der[0] != 0x30.toByte()) throw CasKeyException()
    val length = der[1].toInt() and 255
    val sizeBytes = if (length < 128) 0 else length - 128
    if (sizeBytes !in 0..2 || length == 128) throw CasKeyException()
    val contentLength = if (sizeBytes == 0) length else
        (0 until sizeBytes).fold(0) { value, i -> value * 256 + (der[i + 2].toInt() and 255) }
    if (contentLength + sizeBytes + 2 != der.size) throw CasKeyException()
    when (der[sizeBytes + 2].toInt()) {
        0x30 -> return der // AlgorithmIdentifier, already SPKI
        0x02 -> Unit // RSAPublicKey starts with the modulus
        else -> throw CasKeyException()
    }
    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val n = content.size
        val len = when {
            n < 128 -> byteArrayOf(n.toByte())
            n < 256 -> byteArrayOf(0x81.toByte(), n.toByte())
            else -> byteArrayOf(0x82.toByte(), (n ushr 8).toByte(), n.toByte())
        }
        return byteArrayOf(tag.toByte()) + len + content
    }
    val rsaEncryption = byteArrayOf(
        0x30, 0x0d, 0x06, 0x09, 0x2a, 0x86.toByte(), 0x48, 0x86.toByte(),
        0xf7.toByte(), 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00,
    )
    return tlv(0x30, rsaEncryption + tlv(0x03, byteArrayOf(0) + der))
}

internal fun casEncryptPassword(key: String, password: String): String {
    val der = try {
        val normalized = key.trim().removeSurrounding("-----BEGIN PUBLIC KEY-----", "-----END PUBLIC KEY-----")
            .removeSurrounding("-----BEGIN RSA PUBLIC KEY-----", "-----END RSA PUBLIC KEY-----")
            .filterNot(Char::isWhitespace)
        spki(Base64.decode(normalized))
    } catch (_: IllegalArgumentException) {
        throw CasKeyException()
    }
    val bytes = password.encodeToByteArray()
    return try {
        val encrypted = casRsaPkcs1(der, bytes)
        check(encrypted.isNotEmpty())
        "__RSA__" + Base64.encode(encrypted)
    } catch (cancel: CancellationException) {
        throw cancel
    } finally {
        bytes.fill(0)
    }
}
