package com.xjtu.toolbox.plugin

/**
 * iOS 侧插件签名校验与流式 SHA-256 占位实现。
 * 真实 Apple Security / CommonCrypto 实现归属 #1184，由 @yibinlin6 接入。
 */
internal actual fun verifyPluginEcdsa(key: ByteArray, bytes: ByteArray, signature: ByteArray): Boolean =
    throw NotImplementedError("iOS 侧插件校验由 #1184 接入")

internal actual fun pluginStreamSha256(feed: ((ByteArray, Int) -> Unit) -> Unit): ByteArray =
    throw NotImplementedError("iOS 侧插件校验由 #1184 接入")
