package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url

/** Check the logical destination even when two different sites share a single gateway origin. */
internal abstract class IsolatedOrigins(private val vpn: WebVpnCodec?) {
    protected abstract fun accepts(url: Url): Boolean
    abstract fun canPost(url: Url): Boolean

    val throughVpn: Boolean get() = vpn != null

    fun logical(url: Url): Url? {
        if (!url.isHttps || url.port != 443 || url.user != null || url.password != null) return null
        val host = url.host.lowercase()
        if (host == WebVpnUrl.INSTITUTION) {
            if (vpn == null) return null
            if (url.encodedPath in setOf("/", "/login", "/login/")) return url
            val plain = vpn.fromVpnUrl(url.toString())?.let(::casUrlOrNull) ?: return null
            return plain.takeIf(::accepts)
        }
        return url.takeIf(::accepts)
    }

    fun wire(url: Url): Url? {
        if (url.protocol == URLProtocol.HTTP) {
            if (vpn == null || !accepts(url)) return null
            return Url(vpn.toVpnUrl(url.toString()))
        }
        val target = logical(url) ?: return null
        if (vpn == null || url.host.equals(WebVpnUrl.INSTITUTION, ignoreCase = true)) return url
        return Url(vpn.toVpnUrl(target.toString()))
    }

    open fun header(name: String, value: String): String? {
        if (name.equals(HttpHeaders.Referrer, ignoreCase = true)) {
            val target = casUrlOrNull(value) ?: return null
            return wire(target)?.toString()
        }
        if (name.equals(HttpHeaders.Origin, ignoreCase = true)) {
            val target = casUrlOrNull(value)?.let(::wire) ?: return null
            return "https://${target.host}"
        }
        return value
    }

    protected fun safePath(path: String): Boolean =
        path.split('/').none { it == "." || it == ".." } &&
            path.none { it == '\\' || it.isISOControl() } &&
            !unsafePathEscape.containsMatchIn(path)

    private companion object {
        val unsafePathEscape = Regex("%(?:00|2e|2f|5c|25)", RegexOption.IGNORE_CASE)
    }
}
