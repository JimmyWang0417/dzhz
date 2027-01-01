@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.auth

import cnames.structs.OH_CryptoAsymCipher
import cnames.structs.OH_CryptoAsymKeyGenerator
import cnames.structs.OH_CryptoSymCipher
import cnames.structs.OH_CryptoSymCipherParams
import cnames.structs.OH_CryptoSymKey
import cnames.structs.OH_CryptoSymKeyGenerator
import cnames.structs.OH_CryptoDigest
import platform.CryptoArchitectureKit.CryptoSymCipherApi.*
import platform.CryptoArchitectureKit.CryptoSymKeyApi.*
import platform.CryptoArchitectureKit.CryptoCommonApi.CRYPTO_DECRYPT_MODE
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

internal actual fun casSha256(message: ByteArray): ByteArray = digest("SHA256", 32, message)
internal actual fun casMd5(message: ByteArray): ByteArray = digest("MD5", 16, message)

private fun digest(algorithm: String, size: Int, message: ByteArray): ByteArray = memScoped {
    val digest = alloc<CPointerVar<OH_CryptoDigest>> { value = null }
    try {
        checkCrypto("$algorithm creation", OH_CryptoDigest_Create(algorithm, digest.ptr))
        val digestHandle = checkNotNull(digest.value)
        if (message.isNotEmpty()) {
            withCryptoInput(message) { input ->
                checkCrypto("$algorithm update", OH_CryptoDigest_Update(digestHandle, input))
            }
        }
        cryptoOutput("$algorithm finalization") { output ->
            OH_CryptoDigest_Final(digestHandle, output)
        }.also { check(it.size == size) { "Unexpected $algorithm digest size" } }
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

internal inline fun <T> MemScope.withCryptoInput(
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

internal inline fun MemScope.cryptoOutput(
    operation: String,
    allowEmpty: Boolean = false,
    block: (CPointer<Crypto_DataBlob>) -> OH_Crypto_ErrCode,
): ByteArray {
    val output = alloc<Crypto_DataBlob> {
        data = null
        len = 0u
    }
    try {
        checkCrypto(operation, block(output.ptr))
        if (allowEmpty && output.len == 0uL) return ByteArray(0)
        check(output.len in 1uL..Int.MAX_VALUE.toULong()) { "$operation returned an invalid output length" }
        return checkNotNull(output.data) { "$operation returned no data" }.readBytes(output.len.toInt())
    } finally {
        OH_Crypto_FreeDataBlob(output.ptr)
    }
}

internal fun checkCrypto(operation: String, status: OH_Crypto_ErrCode) {
    check(status == CRYPTO_SUCCESS) { "$operation failed (Crypto Framework error $status)" }
}

/** AES-CFB is provided by CryptoArchitectureKit. No key material goes through ArkTS. */
internal actual fun webVpnAesCfb128(key: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray {
    require(key.size == 16)
    if (input.isEmpty()) return ByteArray(0)
    return aes128("AES128|CFB|NoPadding", key, key, input, decrypt).also { check(it.size == input.size) }
}

internal actual fun casAesCbc128(key: ByteArray, iv: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray =
    aes128("AES128|CBC|PKCS7", key, iv, input, decrypt)

private fun aes128(algorithm: String, key: ByteArray, iv: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray = memScoped {
    require(key.size == 16 && iv.size == 16)
    val generator = alloc<CPointerVar<OH_CryptoSymKeyGenerator>> { value = null }
    val secret = alloc<CPointerVar<OH_CryptoSymKey>> { value = null }
    val cipher = alloc<CPointerVar<OH_CryptoSymCipher>> { value = null }
    val params = alloc<CPointerVar<OH_CryptoSymCipherParams>> { value = null }
    try {
        checkCrypto("AES importer", OH_CryptoSymKeyGenerator_Create("AES128", generator.ptr))
        checkCrypto("AES cipher", OH_CryptoSymCipher_Create(algorithm, cipher.ptr))
        checkCrypto("AES parameters", OH_CryptoSymCipherParams_Create(params.ptr))
        withCryptoInput(key) { bytes ->
            checkCrypto("AES key", OH_CryptoSymKeyGenerator_Convert(generator.value, bytes, secret.ptr))
        }
        withCryptoInput(iv) { bytes ->
            checkCrypto("AES IV", OH_CryptoSymCipherParams_SetParam(params.value, CRYPTO_IV_DATABLOB, bytes))
            val mode = if (decrypt) CRYPTO_DECRYPT_MODE else CRYPTO_ENCRYPT_MODE
            checkCrypto("AES initialization", OH_CryptoSymCipher_Init(cipher.value, mode, secret.value, params.value))
            withCryptoInput(input) { data ->
                // An entire PKCS7 block may be padding. Other operations still require nonempty output.
                val emptyPlaintext = decrypt && input.size == 16 && algorithm == "AES128|CBC|PKCS7"
                cryptoOutput(algorithm, allowEmpty = emptyPlaintext) { out -> OH_CryptoSymCipher_Final(cipher.value, data, out) }
            }
        }
    } finally {
        cipher.value?.let { OH_CryptoSymCipher_Destroy(it) }
        params.value?.let { OH_CryptoSymCipherParams_Destroy(it) }
        secret.value?.let { OH_CryptoSymKey_Destroy(it) }
        generator.value?.let { OH_CryptoSymKeyGenerator_Destroy(it) }
    }
}

internal actual fun decodeCampusGbk(bytes: ByteArray): String =
    com.xjtu.toolbox.harmony.decodeCampusGbkBytes(bytes)
