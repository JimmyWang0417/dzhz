package com.xjtu.toolbox.webvpn

import io.ktor.http.Url

/** Per browser instance. A login redirect must never resubmit a form or consume the final destination. */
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

    /** An SPA can replace the fragment before PageEnd. Keep the full URL for destination checks. */
    fun isLoadingDocument(url: String): Boolean = loading == url.substringBefore('#')

    fun fail(url: String) {
        if (isLoadingDocument(url)) loading = null
    }

    fun awaitsDestination(url: String) = next != null && canContinue(url)

    /** Only a successful finish of the current main document may consume the pending link. */
    fun finish(url: String, allowGatewayLogin: Boolean = false): String? {
        if (!isLoadingDocument(url)) return null
        loading = null
        if (allowGatewayLogin) gatewayRedirect(url, "GET")?.let { return it }
        if (!awaitsDestination(url)) return null
        return next.also { next = null }
    }
}
