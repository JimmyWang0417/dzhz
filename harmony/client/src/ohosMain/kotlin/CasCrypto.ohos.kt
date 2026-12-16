@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.auth

import cnames.structs.OH_CryptoAsymCipher
import cnames.structs.OH_CryptoAsymKeyGenerator
import cnames.structs.OH_CryptoDigest
import cnames.structs.OH_CryptoKeyPair
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CryptoArchitectureKit.CryptoAsymCipherApi.OH_CryptoAsymCipher_Create
import platform.CryptoArchitectureKit.CryptoAsymCipherApi.OH_CryptoAsymCipher_Destroy
import platform.CryptoArchitectureKit.CryptoAsymCipherApi.OH_CryptoAsymCipher_Final
import platform.CryptoArchitectureKit.CryptoAsymCipherApi.OH_CryptoAsymCipher_Init
import platform.CryptoArchitectureKit.CryptoAsymKeyApi.CRYPTO_DER
import platform.CryptoArchitectureKit.CryptoAsymKeyApi.OH_CryptoAsymKeyGenerator_Convert
import platform.CryptoArchitectureKit.CryptoAsymKeyApi.OH_CryptoAsymKeyGenerator_Create
import platform.CryptoArchitectureKit.CryptoAsymKeyApi.OH_CryptoAsymKeyGenerator_Destroy
import platform.CryptoArchitectureKit.CryptoAsymKeyApi.OH_CryptoKeyPair_Destroy
import platform.CryptoArchitectureKit.CryptoCommonApi.CRYPTO_ENCRYPT_MODE
import platform.CryptoArchitectureKit.CryptoCommonApi.CRYPTO_SUCCESS
import platform.CryptoArchitectureKit.CryptoCommonApi.Crypto_DataBlob
import platform.CryptoArchitectureKit.CryptoCommonApi.OH_Crypto_ErrCode
import platform.CryptoArchitectureKit.CryptoCommonApi.OH_Crypto_FreeDataBlob
import platform.CryptoArchitectureKit.CryptoDigestApi.OH_CryptoDigest_Create
import platform.CryptoArchitectureKit.CryptoDigestApi.OH_CryptoDigest_Final
import platform.CryptoArchitectureKit.CryptoDigestApi.OH_CryptoDigest_Update
import platform.CryptoArchitectureKit.CryptoDigestApi.OH_DigestCrypto_Destroy

internal actual fun casRsaPkcs1(spki: ByteArray, message: ByteArray): ByteArray = memScoped {
    requireSpkiEnvelope(spki)
    val generator = alloc<CPointerVar<OH_CryptoAsymKeyGenerator>> { value = null }
    val keyPair = alloc<CPointerVar<OH_CryptoKeyPair>> { value = null }
    val cipher = alloc<CPointerVar<OH_CryptoAsymCipher>> { value = null }

    try {
        checkCrypto("RSA cipher creation", OH_CryptoAsymCipher_Create("RSA|PKCS1", cipher.ptr))
        val cipherHandle = checkNotNull(cipher.value)

        // The generator name selects the RSA importer. DER conversion uses the supplied modulus.
        checkCrypto("RSA importer creation", OH_CryptoAsymKeyGenerator_Create("RSA2048", generator.ptr))
        val generatorHandle = checkNotNull(generator.value)
        withCryptoInput(spki) { input ->
            checkCrypto(
                "RSA public key import",
                OH_CryptoAsymKeyGenerator_Convert(generatorHandle, CRYPTO_DER, input, null, keyPair.ptr),
            )
        }

        val keyHandle = checkNotNull(keyPair.value)
        checkCrypto("RSA cipher initialization", OH_CryptoAsymCipher_Init(cipherHandle, CRYPTO_ENCRYPT_MODE, keyHandle))
        withCryptoInput(message) { input ->
            cryptoOutput("RSA encryption") { output ->
                OH_CryptoAsymCipher_Final(cipherHandle, input, output)
            }
        }
    } finally {
        cipher.value?.let { OH_CryptoAsymCipher_Destroy(it) }
        keyPair.value?.let { OH_CryptoKeyPair_Destroy(it) }
        generator.value?.let { OH_CryptoAsymKeyGenerator_Destroy(it) }
    }
}

internal actual fun casSha256(message: ByteArray): ByteArray = memScoped {
    val digest = alloc<CPointerVar<OH_CryptoDigest>> { value = null }
    try {
        checkCrypto("SHA-256 creation", OH_CryptoDigest_Create("SHA256", digest.ptr))
        val digestHandle = checkNotNull(digest.value)
        if (message.isNotEmpty()) {
            withCryptoInput(message) { input ->
                checkCrypto("SHA-256 update", OH_CryptoDigest_Update(digestHandle, input))
            }
        }
        cryptoOutput("SHA-256 finalization") { output ->
            OH_CryptoDigest_Final(digestHandle, output)
        }.also { check(it.size == 32) { "Unexpected SHA-256 digest size" } }
    } finally {
        digest.value?.let { OH_DigestCrypto_Destroy(it) }
    }
}

private fun requireSpkiEnvelope(spki: ByteArray) {
    // The SDK also imports raw PKCS#1 DER. SPKI starts with an AlgorithmIdentifier sequence.
    val error = "Expected a DER SubjectPublicKeyInfo public key"
    require(spki.size >= 3 && spki[0] == 0x30.toByte()) { error }
    val lengthOctet = spki[1].toUByte().toInt()
    val lengthBytes = if (lengthOctet < 128) 0 else lengthOctet and 0x7f
    val headerSize = 2 + lengthBytes
    require(lengthOctet != 128 && lengthBytes <= 4 && spki.size > headerSize) { error }

    var length = lengthOctet.toLong()
    if (lengthBytes > 0) {
        require(spki[2] != 0.toByte()) { error }
        length = 0
        for (index in 2 until headerSize) {
            length = (length shl 8) or spki[index].toUByte().toLong()
        }
        require(length >= 128) { error }
    }
    require(length == (spki.size - headerSize).toLong() && spki[headerSize] == 0x30.toByte()) { error }
}

private inline fun <T> MemScope.withCryptoInput(
    bytes: ByteArray,
    block: (CPointer<Crypto_DataBlob>) -> T,
): T {
    val input = alloc<Crypto_DataBlob>()
    input.len = bytes.size.toULong()
    if (bytes.isEmpty()) {
        input.data = alloc<UByteVar> { value = 0u }.ptr
        return block(input.ptr)
    }
    return bytes.usePinned {
        input.data = it.addressOf(0).reinterpret()
        block(input.ptr)
    }
}

private inline fun MemScope.cryptoOutput(
    operation: String,
    block: (CPointer<Crypto_DataBlob>) -> OH_Crypto_ErrCode,
): ByteArray {
    val output = alloc<Crypto_DataBlob> {
        data = null
        len = 0u
    }
    try {
        checkCrypto(operation, block(output.ptr))
        check(output.len in 1uL..Int.MAX_VALUE.toULong()) { "$operation returned an invalid output length" }
        return checkNotNull(output.data) { "$operation returned no data" }.readBytes(output.len.toInt())
    } finally {
        OH_Crypto_FreeDataBlob(output.ptr)
    }
}

private fun checkCrypto(operation: String, status: OH_Crypto_ErrCode) {
    check(status == CRYPTO_SUCCESS) { "$operation failed (Crypto Framework error $status)" }
}
