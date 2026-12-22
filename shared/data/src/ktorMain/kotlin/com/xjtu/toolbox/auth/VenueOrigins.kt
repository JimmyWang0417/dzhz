package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url

/** The plain venue address is only a logical destination inside the university HTTPS proxy. */
internal class VenueOrigins(vpn: WebVpnCodec) : IsolatedOrigins(vpn) {
    override fun accepts(url: Url): Boolean {
        if (url.user != null || url.password != null || !safePath(url.encodedPath)) return false
        if (isVenue(url)) return url.encodedPath.startsWith("/web/") || url.encodedPath == VenueEndpoint.CAPTCHA.path
        if (!url.isHttps || url.port != 443) return false
        return when (url.host.lowercase()) {
            // Phone verification carries its state in JSON, never in a link.
            XJTULogin.CAS_HOST -> acceptsCasPath(url.encodedPath) &&
                (!url.encodedPath.startsWith("/attest/") || (url.parameters.isEmpty() && url.fragment.isEmpty()))
            CampusOAuth.HOST -> url.encodedPath.startsWith(CampusOAuth.ROOT)
            else -> false
        }
    }

    override fun header(name: String, value: String): String? =
        if (name.equals(HttpHeaders.Origin, true) && value == VenueLogin.BASE_URL)
            WebVpnUrl.GATEWAY_ORIGIN
        else super.header(name, value)

    override fun canPost(url: Url) = accepts(url) && (
        url.host.equals(XJTULogin.CAS_HOST, true) && canPostCasPath(url.encodedPath) ||
        isVenue(url) && VenueEndpoint.accepts(url.encodedPath, post = true))

    override fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers =
        resolveRedirect(source, wireSource, headers)

    fun expired(response: CasResponse): Boolean {
        if (CasLoginPages.isAuthStatus(response.code) || VenueLogin.expired(response.casUrl.encodedPath, response.text) ||
            XJTULogin.isAuthFailureResponse(response.text)) return true
        if (response.code !in 300..399) return false
        val next = response.casHeader(HttpHeaders.Location)?.let(response.requestUrl::casResolve)
            ?.let(::wire)?.let(::logical) ?: return false
        return WebVpnUrl.isLoginLanding(next) || XJTULogin.isCasLoginUrl(next) ||
            isVenue(next) && VenueLogin.expired(next.encodedPath, null)
    }

    companion object {
        private val base = Url(VenueLogin.BASE_URL)
        private fun isVenue(url: Url) =
            url.host == base.host && url.port == base.port && url.protocol == base.protocol

        fun checkBusinessRequest(request: CasRequest) {
            val url = Url(request.url)
            require(isVenue(url) && url.user == null && url.password == null && request.json == null)
            require(VenueEndpoint.accepts(url.encodedPath, post = request.form != null))
            require(request.headers.all { (key, value) ->
                when (key) {
                    "Origin" -> value == VenueLogin.BASE_URL
                    "Referer" -> value.startsWith(VenueLogin.PAY_BASE_URL + "/")
                    CasRequest.AJAX_HEADER.first -> CasRequest.isAjaxHeader(key, value)
                    else -> false
                }
            })
        }
    }
}
