package com.xjtu.toolbox.plugin

/**
 * iOS 侧插件验签与摘要占位实现。
 * 真实 Apple Security / CommonCrypto 实现归属 #1184，由 @yibinlin6 接入。
 */
internal actual fun verifyPluginEcdsa(key: ByteArray, bytes: ByteArray, signature: ByteArray): Boolean =
    throw NotImplementedError("iOS 侧加密由 #1184 @yibinlin6 接入")

internal actual fun pluginStreamSha256(feed: ((ByteArray, Int) -> Unit) -> Unit): ByteArray =
    throw NotImplementedError("iOS 侧加密由 #1184 @yibinlin6 接入")
