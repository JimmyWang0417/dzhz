package com.xjtu.toolbox.auth

import com.xjtu.toolbox.jiaocai.JiaocaiLogin
import com.xjtu.toolbox.jiaocai1.Jiaocai1ApiCore
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url

/** The textbook CAS flow is the only client allowed to visit the approved external SSO origin. */
internal class TextbookOrigins(private val vpn: WebVpnCodec? = null) {
    val throughVpn: Boolean get() = vpn != null

    fun logical(url: Url): Url? {
        if (!url.isHttps || url.port != 443 || url.user != null || url.password != null) return null
        val host = url.host.lowercase()
        if (host == WebVpnUrl.INSTITUTION) {
            if (vpn == null) return null
            if (url.encodedPath in setOf("/", "/login", "/login/")) return url
            val plain = vpn.fromVpnUrl(url.toString())?.let(::casUrlOrNull) ?: return null
            return plain.takeIf(::isTextbookTarget)
        }
        return url.takeIf(::isTextbookTarget)
    }

    fun wire(url: Url): Url? {
        // The legacy reader is reachable only through the authenticated HTTPS gateway.
        if (url.protocol == URLProtocol.HTTP) {
            if (vpn == null || !isLegacyReader(url)) return null
            return Url(vpn.toVpnUrl(url.toString()))
        }
        val target = logical(url) ?: return null
        if (vpn == null || url.host.equals(WebVpnUrl.INSTITUTION, ignoreCase = true)) return url
        return Url(vpn.toVpnUrl(target.toString()))
    }

    fun header(name: String, value: String): String? {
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

    fun canPost(url: Url): Boolean = when (url.host.lowercase()) {
        CAS_HOST -> url.isHttps && url.encodedPath.startsWith("/cas/")
        Jiaocai1ApiCore.HOST -> url.isHttps && url.encodedPath == "/front/book/search/index"
        else -> false
    }

    private fun isTextbookTarget(url: Url): Boolean {
        if (url.user != null || url.password != null || !safePath(url.encodedPath)) return false
        if (!url.isHttps || url.port != 443) return isLegacyReader(url)
        return when (url.host.lowercase()) {
            CAS_HOST -> url.encodedPath.startsWith("/cas/")
            JiaocaiLogin.HOST, Jiaocai1ApiCore.HOST, PORTAL -> true
            else -> false
        }
    }

    private fun safePath(path: String): Boolean =
        path.split('/').none { it == "." || it == ".." } &&
            path.none { it == '\\' || it.isISOControl() } &&
            !unsafePathEscape.containsMatchIn(path)

    private fun isLegacyReader(url: Url): Boolean =
        url.user == null && url.password == null &&
            url.protocol == URLProtocol.HTTP && url.port == 9088 &&
            url.host.equals(Jiaocai1ApiCore.HOST, ignoreCase = true) && url.encodedPath == "/guajie/common"

    private companion object {
        const val CAS_HOST = "login.xjtu.edu.cn"
        const val PORTAL = "portal.chaoxing.com"
        val unsafePathEscape = Regex("%(?:00|2e|2f|5c|25)", RegexOption.IGNORE_CASE)
    }
}
