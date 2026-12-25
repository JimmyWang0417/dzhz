package com.xjtu.toolbox.webvpn

import io.ktor.http.Url

/** 每个浏览器实例独立一份；登录跳转绝不能重提表单或提前消费最终目标地址。 */
class BrowserContinuation(
    then: String,
    private val canContinue: (String) -> Boolean,
) {
    private var next = then.takeIf { it.isNotBlank() }
    private var attempts = 0
    private var loading: String? = null

    fun gatewayRedirect(raw: String, method: String): String? {
        if (attempts >= 2 || method != "GET" || !raw.startsWith("https://", ignoreCase = true)) return null
        val authority = raw.substring(8).takeWhile { it !in "/?#" }.lowercase()
        if (authority != WebVpnUrl.INSTITUTION && authority != "${WebVpnUrl.INSTITUTION}:443") return null
        if (raw.any { it == '\\' || it.isWhitespace() || it.isISOControl() }) return null
        val url = runCatching { Url(raw) }.getOrNull() ?: return null
        if (!WebVpnUrl.isLoginLanding(url)) return null
        loading = null
        attempts++
        return WebVpnUrl.LOGIN_URL
    }

    fun start(url: String) {
        loading = url.substringBefore('#')
    }

    /** SPA 可能在 PageEnd 前替换 fragment，需保留完整 URL 用于目标校验。 */
    fun isLoadingDocument(url: String): Boolean = loading == url.substringBefore('#')

    fun fail(url: String) {
        if (isLoadingDocument(url)) loading = null
    }

    fun awaitsDestination(url: String) = next != null && canContinue(url)

    /** 仅当当前主文档成功加载完成时，才消费待续链接。 */
    fun finish(url: String, allowGatewayLogin: Boolean = false): String? {
        if (!isLoadingDocument(url)) return null
        loading = null
        if (allowGatewayLogin) gatewayRedirect(url, "GET")?.let { return it }
        if (!awaitsDestination(url)) return null
        return next.also { next = null }
    }
}
