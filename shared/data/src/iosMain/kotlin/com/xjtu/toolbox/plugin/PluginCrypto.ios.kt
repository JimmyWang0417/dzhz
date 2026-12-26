@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.derBody
import com.xjtu.toolbox.platform.publicSecKey
import com.xjtu.toolbox.platform.useCfData
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_SHA256_CTX
import platform.CoreCrypto.CC_SHA256_Final
import platform.CoreCrypto.CC_SHA256_Init
import platform.CoreCrypto.CC_SHA256_Update
import platform.CoreFoundation.CFRelease
import platform.Security.SecKeyVerifySignature
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecKeyAlgorithmECDSASignatureMessageX962SHA256

/** 苹果只收未压缩的椭圆曲线点（04 || X || Y），从 SPKI 里取出来。 */
internal actual fun verifyPluginEcdsa(key: ByteArray, bytes: ByteArray, signature: ByteArray): Boolean {
    val point = runCatching {
        val outer = derBody(key, 0, 0x30)
        val algorithm = derBody(key, outer.first, 0x30)
        val bits = derBody(key, algorithm.last + 1, 0x03)
        key.copyOfRange(bits.first + 1, bits.last + 1)
    }.getOrNull() ?: return false
    val secKey = publicSecKey(point, kSecAttrKeyTypeECSECPrimeRandom) ?: return false
    try {
        return useCfData(bytes) { message ->
            useCfData(signature) { mark ->
                SecKeyVerifySignature(secKey, kSecKeyAlgorithmECDSASignatureMessageX962SHA256, message, mark, null)
            }
        }
    } finally {
        CFRelease(secKey)
    }
}

internal actual fun pluginStreamSha256(feed: ((ByteArray, Int) -> Unit) -> Unit): ByteArray = memScoped {
    val context = alloc<CC_SHA256_CTX>()
    CC_SHA256_Init(context.ptr)
    feed { bytes, count ->
        if (count > 0) bytes.usePinned { CC_SHA256_Update(context.ptr, it.addressOf(0), count.convert()) }
    }
    ByteArray(32).also { out ->
        out.usePinned { CC_SHA256_Final(it.addressOf(0).reinterpret(), context.ptr) }
    }
}
