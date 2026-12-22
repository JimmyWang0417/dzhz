package com.xjtu.toolbox.auth

import com.xjtu.toolbox.jiaocai.JiaocaiLogin
import com.xjtu.toolbox.jiaocai1.Jiaocai1ApiCore
import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.URLProtocol
import io.ktor.http.Url

/** The textbook CAS flow is the only client allowed to visit the approved external SSO origin. */
internal class TextbookOrigins(vpn: WebVpnCodec? = null) : IsolatedOrigins(vpn) {
    override fun canPost(url: Url): Boolean = when (url.host.lowercase()) {
        XJTULogin.CAS_HOST -> url.isCasOrigin() && canPostCasPath(url.encodedPath)
        Jiaocai1ApiCore.HOST -> url.isHttps && url.encodedPath == Jiaocai1ApiCore.SEARCH_PATH
        else -> false
    }

    override fun accepts(url: Url): Boolean {
        if (url.user != null || url.password != null || !safePath(url.encodedPath)) return false
        if (!url.isHttps || url.port != 443) return isLegacyReader(url)
        return when (url.host.lowercase()) {
            XJTULogin.CAS_HOST -> acceptsCasPath(url.encodedPath)
            JiaocaiLogin.HOST, Jiaocai1ApiCore.HOST, PORTAL -> true
            else -> false
        }
    }

    private fun isLegacyReader(url: Url): Boolean =
        url.user == null && url.password == null &&
            url.protocol == URLProtocol.HTTP && url.port == legacy.port &&
            url.host.equals(Jiaocai1ApiCore.HOST, ignoreCase = true) && url.encodedPath == Jiaocai1ApiCore.LEGACY_PATH

    private companion object {
        val legacy = Url(Jiaocai1ApiCore.LEGACY_BASE)
        const val PORTAL = "portal.chaoxing.com"
    }
}
