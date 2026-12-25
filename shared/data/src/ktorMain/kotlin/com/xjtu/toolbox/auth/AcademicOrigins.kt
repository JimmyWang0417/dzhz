package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.encodedPath

/** 供后续 PR 接入移动教务、收件箱、扫码登录与官方服务白名单的扩展钩子。 */
internal interface AcademicSiteHooks {
    fun acceptsSite(type: LoginType, url: Url): Boolean = false
    fun canPostSite(type: LoginType, url: Url): Boolean = false
    fun acceptsExtraCas(type: LoginType, url: Url, post: Boolean): Boolean = false
    fun filterRedirectHeaders(
        type: LoginType,
        source: Url,
        wireSource: Url,
        headers: Headers,
        vpn: WebVpnCodec,
    ): Headers? = null
    fun filterHeader(type: LoginType, name: String, value: String, vpn: WebVpnCodec): String? = null
}

/** 教务与一网通办虽然都走 CAS，但仍分开维护 Cookie 存储与业务接口白名单。 */
internal class AcademicOrigins(
    val type: LoginType,
    private val vpn: WebVpnCodec,
    private val hooks: AcademicSiteHooks? = CampusLifeSiteHooks,
) : RestrictedCasOrigins(vpn) {
    init {
        require(type == LoginType.JWXT || type == LoginType.YWTB || hooks != null)
    }

    override fun acceptsSite(url: Url): Boolean {
        if (url.fragment.isNotEmpty()) return false
        val path = url.encodedPath
        if (type != LoginType.YWTB && url.host == CampusOAuth.HOST) {
            return CampusOAuth.isAuthorization(path)
        }
        return when (type) {
            LoginType.JWXT -> acceptsJwxt(url, path)
            LoginType.YWTB -> url.toString() == CampusNetworkCheck.URL ||
                YwtbLogin.landingTicket(url) != null ||
                hooks?.acceptsSite(type, url) == true
            else -> hooks?.acceptsSite(type, url) == true
        }
    }

    private fun acceptsJwxt(url: Url, path: String): Boolean =
        JwxtLogin.atSite(url) && (
            path == jwxt.encodedPath ||
                path == JwxtSite.HOME_PATH ||
                path.startsWith("/jwapp/sys/pubauthapp/") ||
                JwxtEndpoint.resolve(url.toString()) != null
            )

    override fun canPostSite(url: Url): Boolean = when (type) {
        LoginType.JWXT -> JwxtEndpoint.resolve(url.toString())?.post == true
        else -> hooks?.canPostSite(type, url) == true
    }

    override fun acceptsExtraCas(url: Url, post: Boolean): Boolean =
        hooks?.acceptsExtraCas(type, url, post) == true

    override fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers {
        hooks?.filterRedirectHeaders(type, source, wireSource, headers, vpn)?.let { return it }
        val normalized = super.redirectHeaders(source, wireSource, headers)
        val location = normalized[HttpHeaders.Location]
        // 禁止在 CAS 跳转链中自动跟进仅限用户主动触发的额外 CAS 接口（如扫码确认）。
        if (location != null && casUrlOrNull(location)?.let { acceptsExtraCas(it, post = false) } == true) {
            throw CasOriginRejected()
        }
        return normalized
    }

    override fun header(name: String, value: String): String? {
        if (name.equals(HttpHeaders.Accept, true)) return value
        if (name.equals(HttpHeaders.Referrer, true)) {
            return hooks?.filterHeader(type, name, value, vpn) ?: super.header(name, value)
        }
        if (type == LoginType.JWXT && CasRequest.isAjaxHeader(name, value)) return value
        if (type == LoginType.YWTB && isYwtbTokenHeader(name)) return value
        return hooks?.filterHeader(type, name, value, vpn)
    }

    private fun isYwtbTokenHeader(name: String): Boolean =
        name.equals(YwtbToken.HEADER, true) || name.equals(YwtbToken.SUBJECT_HEADER, true)

    private companion object {
        val jwxt = Url(XJTULogin.JWXT_URL)
    }
}
