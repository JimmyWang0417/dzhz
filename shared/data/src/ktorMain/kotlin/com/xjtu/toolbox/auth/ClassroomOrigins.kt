package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.Url

/** Same mandatory gateway as JsSession. Keep the classroom token inside this isolated session. */
internal class ClassroomOrigins(vpn: WebVpnCodec) : IsolatedOrigins(vpn) {
    override fun accepts(url: Url): Boolean {
        if (!url.isHttps || url.port != 443 || url.user != null || url.password != null ||
            !safePath(url.encodedPath)) return false
        return when (url.host.lowercase()) {
            "login.xjtu.edu.cn" -> url.encodedPath.startsWith("/cas/")
            "org.xjtu.edu.cn" -> url.encodedPath.startsWith("/openplatform/")
            "js.xjtu.edu.cn" -> url.encodedPath == "/" || isApi(url)
            else -> false
        }
    }

    private fun isApi(url: Url) = url.toString() == JsLogin.EXCHANGE_URL || url.toString() == JsLogin.SCHEDULE_URL

    override fun canPost(url: Url) = accepts(url) && (url.host == "login.xjtu.edu.cn" || isApi(url))
}
