package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodedPath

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
            if (WebVpnUrl.isGatewayRoot(url.encodedPath)) return url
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

    /** Optional normalization before either the transport or a single-hop login consumes Location. */
    open fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers = headers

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

    protected fun resolveRedirect(source: Url, wireSource: Url, headers: Headers): Headers {
        val locations = headers.getAll(HttpHeaders.Location) ?: return headers
        val raw = locations.singleOrNull() ?: throw CasOriginRejected()
        if (raw.isBlank() || raw.startsWith('#') || raw.any { it == '\\' || it.isWhitespace() || it.isISOControl() }) {
            throw CasOriginRejected()
        }
        // A wrapped root path belongs to the gateway. A business path such as /face/detect
        // belongs to the logical host, even though both were returned by the gateway.
        val path = raw.substringBefore('?').substringBefore('#')
        val base = when {
            WebVpnUrl.isLoginPath(path) || gatewayPath.containsMatchIn(path) -> wireSource
            path.startsWith("/cas/") -> Url("https://${XJTULogin.CAS_HOST}/")
            else -> source
        }
        // Ktor may turn a root-only relative path with a new ticket into an empty path.
        // Build it against the validated authority, with no old query or fragment.
        val resolved = if (path == "/") casUrlOrNull("${base.protocol.name}://${base.host}$raw") else base.casResolve(raw)
        val next = when {
            resolved == null -> null
            resolved.protocol == URLProtocol.HTTP -> wire(resolved)?.let(::logical)
            else -> logical(resolved)
        } ?: throw CasOriginRejected()
        return Headers.build {
            headers.forEach { name, values ->
                if (!name.equals(HttpHeaders.Location, true)) appendAll(name, values)
            }
            append(HttpHeaders.Location, next.toString())
        }
    }

    protected fun safePath(path: String): Boolean =
        path.split('/').none { it == "." || it == ".." } &&
            path.none { it == '\\' || it.isISOControl() } &&
            !unsafePathEscape.containsMatchIn(path)

    // Venue also uses CAS and phone verification, but has different business and redirect rules.
    protected fun acceptsCasPath(path: String) = CasEndpoint.accepts(path, post = false)
    protected fun canPostCasPath(path: String) = CasEndpoint.accepts(path, post = true)

    private companion object {
        val gatewayPath = Regex("^/https?(?:-[0-9]+)?/")
        val unsafePathEscape = Regex("%(?:00|2e|2f|5c|25)", RegexOption.IGNORE_CASE)
    }
}

/** Apply the common CAS rules before delegating business destinations to each service. */
internal abstract class RestrictedCasOrigins(vpn: WebVpnCodec?) : IsolatedOrigins(vpn) {
    protected open fun acceptsExtraCas(url: Url, post: Boolean): Boolean = false
    protected abstract fun acceptsSite(url: Url): Boolean
    protected abstract fun canPostSite(url: Url): Boolean

    final override fun accepts(url: Url): Boolean {
        val path = url.encodedPath
        if (!url.isCasOrigin() || !safePath(path)) return false
        return if (url.host.equals(XJTULogin.CAS_HOST, true)) acceptsCasPath(path) || acceptsExtraCas(url, false)
        else acceptsSite(url)
    }

    final override fun canPost(url: Url): Boolean {
        if (!accepts(url)) return false
        return if (url.host.equals(XJTULogin.CAS_HOST, true)) canPostCasPath(url.encodedPath) || acceptsExtraCas(url, true)
        else canPostSite(url)
    }

    override fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers =
        resolveRedirect(source, wireSource, headers)

    fun requiresLogin(response: CasResponse): Boolean {
        // A business request redirected to the authentication entry needs renewal even
        // with cas_login=true. During the gateway handshake the same entry is expected.
        fun login(url: Url): Boolean = XJTULogin.isCasLoginUrl(url) ||
            (url.host == WebVpnUrl.INSTITUTION && WebVpnUrl.isLoginPath(url.encodedPath) &&
                url.parameters["ticket"] == null)
        if (response.code == 401 || login(response.casUrl)) return true
        if (response.code !in 300..399) return false
        val next = response.casHeader(HttpHeaders.Location)?.let(::casUrlOrNull)?.let(::logical)
        return next != null && login(next)
    }

}
