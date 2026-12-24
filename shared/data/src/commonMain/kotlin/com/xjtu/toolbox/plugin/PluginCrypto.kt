package com.xjtu.toolbox.plugin

internal expect fun verifyPluginEcdsa(key: ByteArray, bytes: ByteArray, signature: ByteArray): Boolean
internal expect fun pluginStreamSha256(feed: ((ByteArray, Int) -> Unit) -> Unit): ByteArray
