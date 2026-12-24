package com.xjtu.toolbox.auth

/**
 * iOS 侧加密占位实现。
 * 真实 Apple Security / CommonCrypto 实现归属 #1184，由 @yibinlin6 接入。
 */
internal actual fun casRsaPkcs1(spki: ByteArray, message: ByteArray): ByteArray =
    throw NotImplementedError("iOS 侧加密由 #1184 @yibinlin6 接入")

internal actual fun casSha256(message: ByteArray): ByteArray =
    throw NotImplementedError("iOS 侧加密由 #1184 @yibinlin6 接入")

internal actual fun casMd5(message: ByteArray): ByteArray =
    throw NotImplementedError("iOS 侧加密由 #1184 @yibinlin6 接入")

internal actual fun casAesCbc128(key: ByteArray, iv: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray =
    throw NotImplementedError("iOS 侧加密由 #1184 @yibinlin6 接入")

internal actual fun webVpnAesCfb128(key: ByteArray, input: ByteArray, decrypt: Boolean): ByteArray =
    throw NotImplementedError("iOS 侧加密由 #1184 @yibinlin6 接入")
