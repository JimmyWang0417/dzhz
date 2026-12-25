package com.xjtu.toolbox.auth

import com.xjtu.toolbox.judge.QmsProtocol
import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.encodedPath

/** 仅允许该网关会话访问 QMS 登录落地页和已登记的评教问卷接口。 */
internal class QmsOrigins(vpn: WebVpnCodec) : RestrictedCasOrigins(vpn) {
    override fun acceptsSite(url: Url): Boolean {
        if (!url.host.equals(QmsProtocol.HOST, true) || url.fragment.isNotEmpty()) return false
        if (url.encodedPath == QmsProtocol.LOGIN_PATH) {
            return isValidLoginUrl(url)
        }
        return QmsProtocol.methodFor(url.encodedPathAndQuery) != null
    }

    private fun isValidLoginUrl(url: Url): Boolean {
        if (url.encodedPathAndQuery == QmsProtocol.LOGIN_PATH) return true
        return url.parameters.names() == setOf("ticket") &&
            !url.parameters.getAll("ticket")?.singleOrNull().isNullOrBlank()
    }

    override fun canPostSite(url: Url): Boolean = when (QmsProtocol.methodFor(url.encodedPathAndQuery)) {
        "PUT", "PATCH" -> true
        else -> false
    }

    override fun header(name: String, value: String): String? = when {
        name.equals(HttpHeaders.Referrer, true) -> super.header(name, value)
        name.equals(HttpHeaders.Accept, true) -> value
        CasRequest.isAjaxHeader(name, value) -> value
        else -> null
    }
}
