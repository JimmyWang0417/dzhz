package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodedPath

/** 即使多个逻辑站点共享同一个 WebVPN 网关域名，也必须按原始目标逐跳核验。 */
internal abstract class IsolatedOrigins(private val vpn: WebVpnCodec?) {
    protected abstract fun accepts(url: Url): Boolean
    abstract fun canPost(url: Url): Boolean

    val throughVpn: Boolean get() = vpn != null

    protected open fun acceptsGatewayPath(path: String): Boolean = false
    protected open fun upgradeRedirect(url: Url): Url = url

    fun logical(url: Url): Url? = logical(url, redirectSource = null)

    private fun logical(url: Url, redirectSource: Url?): Url? {
        if (!url.isHttps || url.port != 443 || url.user != null || url.password != null) return null
        val host = url.host.lowercase()
        if (host == WebVpnUrl.INSTITUTION) {
            if (vpn == null) return null
            if (WebVpnUrl.isGatewayRoot(url.encodedPath) || acceptsGatewayPath(url.encodedPath)) return url
            val plain = vpn.fromVpnUrl(url.toString())?.let(::casUrlOrNull) ?: return null
            // CAS 有时把网关自己的登录回调也包了一层。仅在这一步还原，票据必须由网关本身签发。
            if (redirectSource != null && redirectSource.isCasOrigin() &&
                redirectSource.host == XJTULogin.CAS_HOST && XJTULogin.isCasLoginUrl(redirectSource) &&
                plain.isCasOrigin() && plain.host == WebVpnUrl.INSTITUTION &&
                WebVpnUrl.isLoginPath(plain.encodedPath) && plain.fragment.isEmpty()
            ) return plain
            val target = if (redirectSource == null) plain else upgradeRedirect(plain)
            return target.takeIf(::accepts)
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

    /** 在传输层或单跳登录消费 Location 之前执行的跳转头归一化钩子。 */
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
        val raw = extractLocation(headers) ?: return headers
        val path = raw.substringBefore('?').substringBefore('#')
        val base = redirectBase(path, source, wireSource)
        val next = resolveRedirectTarget(source, base, path, raw) ?: throw CasOriginRejected()
        return replaceLocation(headers, next.toString())
    }

    private fun extractLocation(headers: Headers): String? {
        val locations = headers.getAll(HttpHeaders.Location) ?: return null
        val raw = locations.singleOrNull() ?: throw CasOriginRejected()
        if (raw.isBlank() || raw.startsWith('#') || hasUnsafeChars(raw)) throw CasOriginRejected()
        return raw
    }

    private fun hasUnsafeChars(value: String): Boolean =
        value.any { it == '\\' || it.isWhitespace() || it.isISOControl() }

    // 网关根路径归属网关自身；业务路径即使由网关返回也归属逻辑主机。
    private fun redirectBase(path: String, source: Url, wireSource: Url): Url = when {
        WebVpnUrl.isLoginPath(path) || gatewayPath.containsMatchIn(path) -> wireSource
        path.startsWith("/cas/") -> Url("https://${XJTULogin.CAS_HOST}/")
        else -> source
    }

    private fun resolveRedirectTarget(source: Url, base: Url, path: String, raw: String): Url? {
        // Ktor 解析带新票据的根相对路径时可能得到空路径，因此直接基于已校验域名拼接。
        val resolved = if (path == "/") casUrlOrNull("${base.protocol.name}://${base.host}$raw") else base.casResolve(raw)
        if (resolved == null) return null
        val target = upgradeRedirect(resolved)
        return if (target.protocol == URLProtocol.HTTP) wire(target)?.let(::logical) else logical(target, source)
    }

    protected fun replaceLocation(headers: Headers, target: String): Headers = Headers.build {
        headers.forEach { name, values ->
            if (!name.equals(HttpHeaders.Location, true)) appendAll(name, values)
        }
        append(HttpHeaders.Location, target)
    }

    protected fun safePath(path: String): Boolean =
        path.split('/').none { it == "." || it == ".." } &&
            path.none { it == '\\' || it.isISOControl() } &&
            !unsafePathEscape.containsMatchIn(path)

    protected fun acceptsCasPath(path: String) = CasEndpoint.accepts(path, post = false)
    protected fun canPostCasPath(path: String) = CasEndpoint.accepts(path, post = true)

    private companion object {
        val gatewayPath = Regex("^/https?(?:-[0-9]+)?/")
        val unsafePathEscape = Regex("%(?:00|2e|2f|5c|25)", RegexOption.IGNORE_CASE)
    }
}

/** 先执行统一的 CAS 白名单与安全校验，再委托子类判定业务站点目标。 */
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
        // 业务请求被跳转到认证入口时需续登；网关握手阶段出现同一入口属正常流程。
        if (response.code == 401 || isLoginUrl(response.casUrl)) return true
        if (response.code !in 300..399) return false
        val next = response.casHeader(HttpHeaders.Location)?.let(::casUrlOrNull)?.let(::logical)
        return next != null && isLoginUrl(next)
    }

    private fun isLoginUrl(url: Url): Boolean =
        XJTULogin.isCasLoginUrl(url) ||
            url.host == WebVpnUrl.INSTITUTION &&
            WebVpnUrl.isLoginPath(url.encodedPath) &&
            url.parameters["ticket"] == null
}
