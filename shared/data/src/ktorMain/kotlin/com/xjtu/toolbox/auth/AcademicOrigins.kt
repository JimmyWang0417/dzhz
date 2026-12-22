package com.xjtu.toolbox.auth

import com.xjtu.toolbox.inbox.SchoolInboxEndpoint
import com.xjtu.toolbox.jwapp.JwappEndpoints
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import com.xjtu.toolbox.ywtb.YwtbProfile
import io.ktor.http.*

/** Separate cookie jars and business endpoints even though all three logins use CAS. */
internal class AcademicOrigins(val type: LoginType, private val vpn: WebVpnCodec) : RestrictedCasOrigins(vpn) {
    init {
        require(type == LoginType.JWXT || type == LoginType.JWAPP || type == LoginType.YWTB)
    }

    override fun acceptsSite(url: Url): Boolean {
        if (url.fragment.isNotEmpty()) return false
        val path = url.encodedPath
        if (type != LoginType.YWTB && url.host == CampusOAuth.HOST) {
            return CampusOAuth.isAuthorization(path)
        }
        return when (type) {
            LoginType.JWXT -> JwxtLogin.atSite(url) && (
                path == jwxt.encodedPath || path == JwxtSite.HOME_PATH ||
                    path.startsWith("/jwapp/sys/pubauthapp/") ||
                    JwxtEndpoint.resolve(url.toString()) != null
                )
            LoginType.JWAPP -> JwappLogin.landingToken(url) != null ||
                JwappEndpoints.matches(url.toString(), post = false) || canPostSite(url)
            LoginType.YWTB -> url.toString() in portalReads || canPostSite(url) ||
                YwtbLogin.landingTicket(url) != null
            else -> false
        }
    }

    override fun canPostSite(url: Url): Boolean = when (type) {
        LoginType.JWXT -> JwxtEndpoint.resolve(url.toString())?.post == true
        LoginType.JWAPP -> JwappEndpoints.matches(url.toString(), post = true)
        LoginType.YWTB -> url.toString() == OfficialServicesQuery.URL
        else -> false
    }

    override fun acceptsExtraCas(url: Url, post: Boolean): Boolean =
        type == LoginType.YWTB && CasQrLogin.acceptsRequest(url.toString(), post)

    // The HTTP callback is a terminal credential, never a request target. Normalize wrapped
    // Locations for the transport's 301–303 landing check without allowing wire(http).
    override fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers {
        if (type == LoginType.JWAPP && (source.host == CampusOAuth.HOST || source.host == XJTULogin.CAS_HOST)) {
            val raw = headers.getAll(HttpHeaders.Location)?.singleOrNull()
            if (raw != null && raw.none { it == '\\' || it.isWhitespace() || it.isISOControl() }) {
                val absolute = if (raw.startsWith("/http")) "${WebVpnUrl.GATEWAY_ORIGIN}$raw" else raw
                val plain = if (absolute.startsWith("https://", true)) vpn.fromVpnUrl(absolute) else absolute
                val target = plain?.let(::casUrlOrNull)
                if (target != null && target.protocol == URLProtocol.HTTP && JwappLogin.landingToken(target) != null) {
                    return Headers.build {
                        headers.forEach { name, values ->
                            if (!name.equals(HttpHeaders.Location, true)) appendAll(name, values)
                        }
                        append(HttpHeaders.Location, target.toString())
                    }
                }
            }
        }
        val normalized = super.redirectHeaders(source, wireSource, headers)
        // QR requests must originate in the shared scanner, never in a CAS redirect chain.
        if (type == LoginType.YWTB && normalized[HttpHeaders.Location]?.let { CasQrLogin.acceptsRequest(it, post = false) } == true) {
            throw CasOriginRejected()
        }
        return normalized
    }

    override fun header(name: String, value: String): String? = when {
        name.equals(HttpHeaders.Accept, true) -> value
        name.equals(HttpHeaders.Referrer, true) ->
            if (type == LoginType.YWTB && value == serviceHeaders["Referer"]) vpn.toVpnUrl(value)
            else super.header(name, value)
        type == LoginType.JWAPP && name.equals(JwappLogin.TOKEN_HEADER, true) -> value
        type == LoginType.JWXT && CasRequest.isAjaxHeader(name, value) -> value
        type != LoginType.YWTB -> null
        name.equals(HttpHeaders.Origin, true) && (value == serviceHeaders["Origin"] || value == CasQrLogin.ORIGIN) ->
            WebVpnUrl.GATEWAY_ORIGIN
        CasQrLogin.isClientHeader(name, value) -> value
        name.equals(YwtbToken.HEADER, true) || name.equals(YwtbToken.SUBJECT_HEADER, true) -> value
        name.lowercase() in terminalHeaders && (value == YwtbProfile.headers[name.lowercase()] ||
            value == serviceHeaders[name.lowercase()]) -> value
        else -> null
    }

    private companion object {
        val jwxt = Url(XJTULogin.JWXT_URL)
        val serviceHeaders = OfficialServicesQuery.headers()
        val terminalHeaders = setOf(YwtbHeaders.DEVICE, YwtbHeaders.TERMINAL)
        val portalReads = SchoolInboxEndpoint.entries.map { it.url }.toSet() +
            YwtbProfile.URL + YwtbProfile.headers.getValue("Referer")
    }
}
