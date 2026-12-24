package com.xjtu.toolbox.auth

import com.xjtu.toolbox.emptyroom.LiveRoomQuery
import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.Url
import io.ktor.http.encodedPath

/** 在直连与 WebVPN 两种模式下均保持智慧教室平台凭据隔离。 */
internal class ClassroomOrigins(vpn: WebVpnCodec?) : RestrictedCasOrigins(vpn) {
    override fun acceptsSite(url: Url): Boolean = when (url.host.lowercase()) {
        CampusOAuth.HOST -> url.encodedPath.startsWith(CampusOAuth.ROOT)
        JsLogin.HOST -> url.encodedPath == "/" || isApi(url) ||
            url.toString() == "${JsLogin.BASE_URL}/roomStatus" ||
            url.toString() in LiveRoomQuery.urls
        else -> false
    }

    private fun isApi(url: Url) = url.toString() == JsLogin.EXCHANGE_URL || url.toString() == JsLogin.SCHEDULE_URL

    override fun canPostSite(url: Url) = isApi(url)
}
