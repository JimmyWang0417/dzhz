package com.xjtu.toolbox.plugin

/** 插件清单 SHA256withECDSA 验签（iOS 真实实现归属 #1184 @yibinlin6）。 */
internal expect fun verifyPluginEcdsa(key: ByteArray, bytes: ByteArray, signature: ByteArray): Boolean

/** 分块流式计算 SHA-256 摘要（iOS 真实实现归属 #1184 @yibinlin6）。 */
internal expect fun pluginStreamSha256(feed: ((ByteArray, Int) -> Unit) -> Unit): ByteArray
