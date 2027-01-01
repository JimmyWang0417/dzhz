@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.plugin

import cnames.structs.OH_CryptoAsymKeyGenerator
import cnames.structs.OH_CryptoKeyPair
import cnames.structs.OH_CryptoVerify
import cnames.structs.OH_CryptoDigest
import com.xjtu.toolbox.auth.checkCrypto
import com.xjtu.toolbox.auth.cryptoOutput
import com.xjtu.toolbox.auth.withCryptoInput
import kotlinx.cinterop.*
import platform.CryptoArchitectureKit.CryptoAsymKeyApi.*
import platform.CryptoArchitectureKit.CryptoCommonApi.CRYPTO_SUCCESS
import platform.CryptoArchitectureKit.CryptoDigestApi.*
import platform.CryptoArchitectureKit.CryptoSignatureApi.*

internal actual fun verifyPluginEcdsa(key: ByteArray, bytes: ByteArray, signature: ByteArray): Boolean = memScoped {
    val generator = alloc<CPointerVar<OH_CryptoAsymKeyGenerator>> { value = null }
    val pair = alloc<CPointerVar<OH_CryptoKeyPair>> { value = null }
    val verifier = alloc<CPointerVar<OH_CryptoVerify>> { value = null }
    try {
        checkCrypto("EC importer", OH_CryptoAsymKeyGenerator_Create("ECC256", generator.ptr))
        val result = withCryptoInput(key) {
            OH_CryptoAsymKeyGenerator_Convert(generator.value, CRYPTO_DER, it, null, pair.ptr)
        }
        if (result != CRYPTO_SUCCESS) return@memScoped false
        val pub = OH_CryptoKeyPair_GetPubKey(pair.value) ?: return@memScoped false
        checkCrypto("ECDSA verifier", OH_CryptoVerify_Create("ECC|SHA256", verifier.ptr))
        if (OH_CryptoVerify_Init(verifier.value, pub) != CRYPTO_SUCCESS) return@memScoped false
        withCryptoInput(bytes) { message ->
            withCryptoInput(signature) { sig -> OH_CryptoVerify_Final(verifier.value, message, sig) }
        }
    } finally {
        verifier.value?.let { OH_CryptoVerify_Destroy(it) }
        pair.value?.let { OH_CryptoKeyPair_Destroy(it) }
        generator.value?.let { OH_CryptoAsymKeyGenerator_Destroy(it) }
    }
}

internal actual fun pluginStreamSha256(feed: ((ByteArray, Int) -> Unit) -> Unit): ByteArray = memScoped {
    val digest = alloc<CPointerVar<OH_CryptoDigest>> { value = null }
    try {
        checkCrypto("SHA256 creation", OH_CryptoDigest_Create("SHA256", digest.ptr))
        val handle = checkNotNull(digest.value)
        feed { bytes, count ->
            require(count in 0..bytes.size)
            if (count == 0) return@feed
            memScoped {
                withCryptoInput(bytes) { data ->
                    data.pointed.len = count.toULong()
                    checkCrypto("SHA256 update", OH_CryptoDigest_Update(handle, data))
                }
            }
        }
        cryptoOutput("SHA256 finalization") { OH_CryptoDigest_Final(handle, it) }.also { check(it.size == 32) }
    } finally {
        digest.value?.let { OH_DigestCrypto_Destroy(it) }
    }
}
