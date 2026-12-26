package com.xjtu.toolbox.auth

import com.xjtu.toolbox.iclassface.IclassfaceLogin
import com.xjtu.toolbox.judge.QmsProtocol
import com.xjtu.toolbox.jwapp.JwappEndpoints
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url

/** 学术业务域在教务/一网通办网关策略之上挂载的移动教务白名单钩子。 */
internal object AcademicDomainsSiteHooks : AcademicSiteHooks {
    override fun acceptsSite(type: LoginType, url: Url): Boolean =
        type == LoginType.JWAPP && (
            JwappLogin.landingToken(url) != null ||
                (url.isHttps && JwappLogin.codeCallbackHttps(url) == url) ||
                JwappEndpoints.matches(url.toString(), post = false) ||
                JwappEndpoints.matches(url.toString(), post = true)
            )

    override fun canPostSite(type: LoginType, url: Url): Boolean =
        type == LoginType.JWAPP && JwappEndpoints.matches(url.toString(), post = true)

    // HTTP 回调地址只是票据载体，绝不作为请求目标；?token= 仅在内存识别，?code= 安全升级为 HTTPS。
    override fun filterRedirectHeaders(
        type: LoginType,
        source: Url,
        wireSource: Url,
        headers: Headers,
        vpn: WebVpnCodec,
    ): Headers? {
        if (type != LoginType.JWAPP) return null
        if (source.host != CampusOAuth.HOST && source.host != XJTULogin.CAS_HOST && source.host != JwappLogin.HOST) {
            return null
        }
        val target = resolveJwappRedirect(source, headers, vpn) ?: return null
        return Headers.build {
            headers.forEach { name, values ->
                if (!name.equals(HttpHeaders.Location, true)) appendAll(name, values)
            }
            append(HttpHeaders.Location, target.toString())
        }
    }

    private fun resolveJwappRedirect(source: Url, headers: Headers, vpn: WebVpnCodec): Url? {
        val raw = headers.getAll(HttpHeaders.Location)?.singleOrNull() ?: return null
        if (raw.any { it == '\\' || it.isWhitespace() || it.isISOControl() }) return null
        val absolute = if (raw.startsWith("/http")) "${WebVpnUrl.GATEWAY_ORIGIN}$raw" else raw
        val plain = if (absolute.startsWith("https://", true)) vpn.fromVpnUrl(absolute) else absolute
        val target = plain?.let(::casUrlOrNull) ?: return null
        if (target.protocol == URLProtocol.HTTP &&
            target.host.equals(JwappLogin.HOST, ignoreCase = true) &&
            JwappLogin.landingToken(target) != null
        ) return target
        if (source.host == CampusOAuth.HOST && target.protocol == URLProtocol.HTTP) {
            return JwappLogin.codeCallbackHttps(target)
        }
        return null
    }

    override fun filterHeader(type: LoginType, name: String, value: String, vpn: WebVpnCodec): String? =
        if (type == LoginType.JWAPP && name.equals(JwappLogin.TOKEN_HEADER, true)) value else null
}

/** 学术域（成绩、考勤、思源学堂、电子凭证、评教）挂载到 [CampusSession] 的站点工厂。 */
internal object AcademicDomainsExtension : CampusSiteExtension {
    override suspend fun createLogin(
        type: LoginType,
        transport: suspend (origins: (WebVpnCodec) -> RestrictedCasOrigins, jar: LoginType) -> CasClient,
        visitor: String,
        rsaKey: String?,
        identity: XJTULogin.AccountType,
    ): XJTULogin? = when (type) {
        LoginType.JWAPP -> JwappLogin(transport({ AcademicOrigins(type, it, AcademicDomainsSiteHooks) }, type), visitor, rsaKey)
        LoginType.LMS -> LmsLogin(transport({ LearningOrigins(type, it) }, type), visitor, rsaKey)
        LoginType.DZPZ -> DzpzLogin(transport({ LearningOrigins(type, it) }, type), visitor, rsaKey)
        LoginType.QMS -> LandingCasLogin(
            QmsProtocol.LOGIN_URL,
            QmsProtocol.HOST,
            transport(::QmsOrigins, type),
            visitor,
            rsaKey,
            requireHttpsCredentials = true,
        )
        LoginType.ATTENDANCE -> com.xjtu.toolbox.attendance.AttendanceLogin(
            transport(::AttendanceOrigins, type),
            visitor,
            rsaKey,
            identity,
        )
        LoginType.ICLASSFACE -> IclassfaceLogin(
            transport(::AttendanceOrigins, LoginType.ATTENDANCE),
            visitor,
            rsaKey,
        )
        else -> null
    }

    override fun isSiteLoginEntry(site: XJTULogin, url: Url): Boolean =
        site is DzpzLogin && DzpzLogin.isLoginEntry(url)

    override fun isSiteAuthFailure(type: LoginType, site: XJTULogin, code: Int, text: String): Boolean =
        site is DzpzLogin && code == 403
}

/** 供创建 Ktor CAS 客户端时接入移动教务 HTTP 落地页与电子成绩单 PDF 上限判定。 */
internal fun academicCasClientHooks(
    isExtraHttpLanding: (CasUrl) -> Boolean = { false },
    isExtraPdfDownload: (CasRequest, CasUrl) -> Boolean = { _, _ -> false },
    accessGuard: (() -> Unit)? = null,
): CasClientHooks = CasClientHooks(
    isHttpLanding = { url -> JwappLogin.landingToken(url) != null || isExtraHttpLanding(url) },
    isPdfDownload = { req, url ->
        req.transcriptPdf && url.host.equals(DzpzLogin.HOST, ignoreCase = true) || isExtraPdfDownload(req, url)
    },
    accessGuard = accessGuard,
)
