package com.xjtu.toolbox.auth

import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.library.LibraryRequests
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Headers
import io.ktor.http.Url
import io.ktor.http.encodedPath

/** 明文图书馆地址仅作为学校 HTTPS WebVPN 网关内的逻辑目标地址。 */
internal class LibraryOrigins(vpn: WebVpnCodec) : IsolatedOrigins(vpn) {
    override fun acceptsGatewayPath(path: String): Boolean = path == PROXY_COOKIE_PATH

    override fun accepts(url: Url): Boolean {
        if (url.user != null || url.password != null || !safePath(url.encodedPath)) return false
        if (isLibrary(url)) return true
        if (!url.isHttps || url.port != 443) return false
        return when (url.host.lowercase()) {
            WebVpnUrl.INSTITUTION -> url.encodedPath == PROXY_COOKIE_PATH
            XJTULogin.CAS_HOST -> acceptsCasPath(url.encodedPath) &&
                (!url.encodedPath.startsWith("/attest/") || (url.parameters.isEmpty() && url.fragment.isEmpty()))
            else -> false
        }
    }

    override fun canPost(url: Url): Boolean = accepts(url) && (
        url.host.equals(XJTULogin.CAS_HOST, true) && canPostCasPath(url.encodedPath) ||
            isLibrary(url) && url.encodedPath == LibraryRequests.MODIFY
        )

    override fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers =
        resolveRedirect(source, wireSource, headers)

    companion object {
        private const val PROXY_COOKIE_PATH = "/wengine-vpn/cookie"
        private val base = Url(LibraryPages.BASE_URL)
        private fun isLibrary(url: Url) =
            url.host == base.host && url.port == base.port && url.protocol == base.protocol
    }
}
