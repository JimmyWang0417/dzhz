@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.auth

import platform.Foundation.create
import platform.Foundation.NSString
import platform.Foundation.NSData
import platform.CoreFoundation.kCFStringEncodingGB_18030_2000
import platform.CoreFoundation.CFStringConvertEncodingToNSStringEncoding
import kotlinx.io.IOException
import kotlinx.cinterop.BetaInteropApi
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.platform.derBody
import com.xjtu.toolbox.platform.publicSecKey
import com.xjtu.toolbox.platform.toByteArrayAndRelease
import com.xjtu.toolbox.platform.useCfData
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.CC_MD5
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCEncrypt
import platform.CoreCrypto.kCCOptionECBMode
import platform.CoreCrypto.kCCOptionPKCS7Padding
import platform.CoreCrypto.kCCSuccess
import platform.CoreFoundation.CFRelease
import platform.Security.SecKeyCreateEncryptedData
import platform.Security.kSecAttrKeyTypeRSA
import platform.Security.kSecKeyAlgorithmRSAEncryptionPKCS1
import platform.posix.size_tVar

private const val AES_BLOCK = 16

/** 苹果只收 PKCS#1 格式的 RSA 公钥，学校给的是外面多包一层算法标识的 SPKI，先把里面那段取出来。 */
internal actual fun casRsaPkcs1(spki: ByteArray, message: ByteArray): ByteArray {
    val pkcs1 = runCatching { rsaBodyOf(spki) }.getOrNull() ?: throw CasKeyException()
    val key = publicSecKey(pkcs1, kSecAttrKeyTypeRSA) ?: throw CasKeyException()
    try {
        return useCfData(message) { plain ->
            SecKeyCreateEncryptedData(key, kSecKeyAlgorithmRSAEncryptionPKCS1, plain, null)
        }?.toByteArrayAndRelease() ?: throw CasKeyException()
    } finally {
        CFRelease(key)
    }
}

/** SPKI = SEQUENCE { SEQUENCE 算法, BIT STRING { 0, PKCS#1 公钥 } }。 */
private fun rsaBodyOf(spki: ByteArray): ByteArray {
    val outer = derBody(spki, 0, 0x30)
    val algorithm = derBody(spki, outer.first, 0x30)
    val bits = derBody(spki, algorithm.last + 1, 0x03)
    require(spki[bits.first].toInt() == 0)
    return spki.copyOfRange(bits.first + 1, bits.last + 1)
}

internal actual fun casSha256(message: ByteArray): ByteArray = digest(message, 32) { data, size, out ->
    CC_SHA256(data, size.convert(), out)
}

internal actual fun casMd5(message: ByteArray): ByteArray = digest(message, 16) { data, size, out ->
    CC_MD5(data, size.convert(), out)
}

private inline fun digest(
    message: ByteArray,
    size: Int,
    hash: (kotlinx.cinterop.CPointer<kotlinx.cinterop.ByteVar>, Int, kotlinx.cinterop.CPointer<kotlinx.cinterop.UByteVar>) -> Unit,
): ByteArray {
    val out = ByteArray(size)
    // 空数组取不了地址，给一个占位，长度仍按 0 传
    val input = if (message.isEmpty()) ByteArray(1) else message
    input.usePinned { data ->
        out.usePinned { target -> hash(data.addressOf(0), message.size, target.addressOf(0).reinterpret()) }
    }
    return out
}

internal actual fun casAesCbc128(key: ByteArray, iv: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray {
    require(key.size == AES_BLOCK && iv.size == AES_BLOCK)
    return aes(key, iv, input, decrypt, kCCOptionPKCS7Padding)
}

/** 与其他端一致：逐块用 AES/ECB 生成密钥流，IV 等于密钥。 */
internal actual fun webVpnAesCfb128(key: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray {
    require(key.size == AES_BLOCK)
    val result = ByteArray(input.size)
    var feedback = key.copyOf()
    var offset = 0
    while (offset < input.size) {
        val stream = aes(key, null, feedback, decrypt = false, options = kCCOptionECBMode)
        val length = minOf(AES_BLOCK, input.size - offset)
        for (index in 0 until length) {
            result[offset + index] = (input[offset + index].toInt() xor stream[index].toInt()).toByte()
        }
        if (offset + AES_BLOCK <= input.size) {
            feedback = (if (decrypt) input else result).copyOfRange(offset, offset + AES_BLOCK)
        }
        offset += AES_BLOCK
    }
    return result
}

private fun aes(key: ByteArray, iv: ByteArray?, input: ByteArray, decrypt: Boolean, options: UInt): ByteArray = memScoped {
    val out = ByteArray(input.size + AES_BLOCK)
    val moved = alloc<size_tVar>()
    val source = if (input.isEmpty()) ByteArray(1) else input
    val vector = iv ?: ByteArray(AES_BLOCK)
    val status = key.usePinned { k ->
        vector.usePinned { v ->
            source.usePinned { s ->
                out.usePinned { o ->
                    CCCrypt(
                        if (decrypt) kCCDecrypt else kCCEncrypt, kCCAlgorithmAES, options,
                        k.addressOf(0), AES_BLOCK.convert(), v.addressOf(0),
                        s.addressOf(0), input.size.convert(),
                        o.addressOf(0), out.size.convert(), moved.ptr,
                    )
                }
            }
        }
    }
    check(status == kCCSuccess) { SharedDataStrings.current.commonAesFailed(status) }
    out.copyOf(moved.value.toInt())
}

@OptIn(BetaInteropApi::class)
internal actual fun decodeCampusGbk(bytes: ByteArray): String {
    val encoding = CFStringConvertEncodingToNSStringEncoding(kCFStringEncodingGB_18030_2000.convert())
    val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.convert()) }
    return NSString.create(data = data, encoding = encoding)?.toString() ?: throw IOException(SharedDataStrings.current.commonCannotDecodeResponse)
}
