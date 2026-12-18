package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.HttpHeaders
import io.ktor.http.Url

/** The plain venue address is only a logical destination inside the university HTTPS proxy. */
internal class VenueOrigins(vpn: WebVpnCodec) : IsolatedOrigins(vpn) {
    override fun accepts(url: Url): Boolean {
        if (url.user != null || url.password != null || !safePath(url.encodedPath)) return false
        if (isVenue(url)) return url.encodedPath.startsWith("/web/") || url.encodedPath == "/gen"
        if (!url.isHttps || url.port != 443) return false
        return when (url.host.lowercase()) {
            "login.xjtu.edu.cn" -> url.encodedPath.startsWith("/cas/")
            "org.xjtu.edu.cn" -> url.encodedPath.startsWith("/openplatform/")
            else -> false
        }
    }

    override fun header(name: String, value: String): String? =
        if (name.equals(HttpHeaders.Origin, true) && value == VenueLogin.BASE_URL)
            "https://${WebVpnUrl.INSTITUTION}"
        else super.header(name, value)

    override fun canPost(url: Url) = accepts(url) && (url.host == "login.xjtu.edu.cn" ||
        isVenue(url) && url.encodedPath in writes)

    fun expired(response: CasResponse): Boolean {
        if (response.code == 401 || VenueLogin.expired(response.casUrl.encodedPath, response.text) ||
            XJTULogin.isAuthFailureResponse(response.text)) return true
        if (response.code !in 300..399) return false
        val next = response.casHeader(HttpHeaders.Location)?.let(response.requestUrl::casResolve)
            ?.let(::wire)?.let(::logical) ?: return false
        return WebVpnUrl.isLoginLanding(next) || XJTULogin.isCasLoginUrl(next) ||
            isVenue(next) && VenueLogin.expired(next.encodedPath, null)
    }

    companion object {
        private val base = Url(VenueLogin.BASE_URL)
        private val writes = setOf("/web/order/tobook.html", "/web/order/delorder.html")
        private val reads = setOf("/web/product/productData.html", "/web/product/findOkArea.html",
            "/web/product/findLockArea.html", "/web/yyuser/searchorder.html", "/gen")
        private fun isVenue(url: Url) =
            url.host == base.host && url.port == base.port && url.protocol == base.protocol

        fun checkBusinessRequest(request: CasRequest) {
            val url = Url(request.url)
            require(isVenue(url) && url.user == null && url.password == null && request.json == null)
            require(url.encodedPath in (if (request.form == null) reads else writes))
            require(request.headers.all { (key, value) ->
                when (key) {
                    "Origin" -> value == VenueLogin.BASE_URL
                    "Referer" -> value.startsWith(VenueLogin.PAY_BASE_URL + "/")
                    "X-Requested-With" -> value == "XMLHttpRequest"
                    else -> false
                }
            })
        }
    }
}
