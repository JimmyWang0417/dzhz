package com.xjtu.toolbox.auth

import com.xjtu.toolbox.judge.QmsProtocol
import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.*

/** Only the QMS landing page and the shared questionnaire API belong to this gateway session. */
internal class QmsOrigins(vpn: WebVpnCodec) : RestrictedCasOrigins(vpn) {
    override fun acceptsSite(url: Url): Boolean {
        if (!url.host.equals(QmsProtocol.HOST, true) || url.fragment.isNotEmpty()) return false
        if (url.encodedPath == QmsProtocol.LOGIN_PATH) {
            return url.encodedPathAndQuery == QmsProtocol.LOGIN_PATH ||
                (url.parameters.names() == setOf("ticket") &&
                    !url.parameters.getAll("ticket")?.singleOrNull().isNullOrBlank())
        }
        return QmsProtocol.methodFor(url.encodedPathAndQuery) != null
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
