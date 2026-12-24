package com.xjtu.toolbox.platform

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** iOS：Kotlin 标准库的 URL-safe Base64，行为与 jvm 一致（编码无填充，解码两种都收）。 */
@OptIn(ExperimentalEncodingApi::class)
actual fun base64UrlEncode(bytes: ByteArray): String =
    Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)

@OptIn(ExperimentalEncodingApi::class)
actual fun base64UrlDecode(text: String): ByteArray? =
    runCatching { Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(text) }.getOrNull()
