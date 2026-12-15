package com.xjtu.toolbox.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 浏览器能力在 `:web` 上能不能用的机器可验那一半。 */
class WebBrowserCapabilitiesTest {

    @Test
    fun `安全上下文里剪贴板与 crypto.subtle 真的在（D12 ③ 的前置）`() {
        assertTrue(
            WebBrowserCapabilities.secureContext,
            "karma 跑在 localhost 上，而 localhost 属安全上下文 —— 这一条不该是 false" +
                "（判据：web/.../WebBrowserCapabilities.kt 的 KDoc）",
        )
        assertTrue(
            WebBrowserCapabilities.clipboardWriteText,
            "安全上下文里 navigator.clipboard.writeText 应当在 —— 共享屏里的「复制文字 / 复制验证码 /" +
                "长按复制」走的就是它（CMP 在 wasm 上的 ClipboardManager）",
        )
        assertTrue(
            WebBrowserCapabilities.webCrypto,
            "安全上下文里 crypto.subtle 应当在（本端没有消费方，但它是「能不能把 WebVPN 搬到浏览器」" +
                "那条最小可行方案的前提）",
        )
    }

}
