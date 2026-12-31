package com.xjtu.toolbox.auth

import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url

/** 在学术域钩子之上补充扫码确认接口（仅用户主动触发时放行）的白名单策略。 */
internal object CampusLifeSiteHooks : AcademicSiteHooks {
    override fun acceptsSite(type: LoginType, url: Url): Boolean =
        AcademicDomainsSiteHooks.acceptsSite(type, url)

    override fun canPostSite(type: LoginType, url: Url): Boolean =
        AcademicDomainsSiteHooks.canPostSite(type, url)

    override fun acceptsExtraCas(type: LoginType, url: Url, post: Boolean): Boolean =
        type == LoginType.YWTB && CasQrLogin.acceptsRequest(url.toString(), post)

    override fun filterRedirectHeaders(
        type: LoginType,
        source: Url,
        wireSource: Url,
        headers: Headers,
        vpn: WebVpnCodec,
    ): Headers? = AcademicDomainsSiteHooks.filterRedirectHeaders(type, source, wireSource, headers, vpn)

    override fun filterHeader(type: LoginType, name: String, value: String, vpn: WebVpnCodec): String? {
        AcademicDomainsSiteHooks.filterHeader(type, name, value, vpn)?.let { return it }
        if (type != LoginType.YWTB) return null
        if (name.equals(HttpHeaders.Origin, true) && value == CasQrLogin.ORIGIN) {
            return WebVpnUrl.GATEWAY_ORIGIN
        }
        return value.takeIf { CasQrLogin.isClientHeader(name, value) }
    }
}

/** 校园生活域（校园卡、餐券、场馆、学工、图书馆、体育体测）挂载到 [CampusSession] 的站点工厂。 */
internal object CampusLifeDomainsExtension : CampusSiteExtension {
    override fun gatewayScope(type: LoginType): GatewayScope? = AcademicDomainsExtension.gatewayScope(type) ?: when (type) {
        LoginType.CAMPUS_CARD, LoginType.COUPON, LoginType.FITNESS -> GatewayScope(type) { CampusLifeOrigins(type, it) }
        LoginType.SS -> GatewayScope(type, ::SsOrigins)
        else -> null
    }

    override fun createLogin(
        type: LoginType,
        client: CasClient,
        visitor: String,
        rsaKey: String?,
        identity: XJTULogin.AccountType,
    ): XJTULogin? = AcademicDomainsExtension.createLogin(type, client, visitor, rsaKey, identity) ?: when (type) {
        LoginType.CAMPUS_CARD -> CampusCardLogin(client, visitor)
        LoginType.COUPON -> CouponLogin(client, visitor, rsaKey)
        LoginType.SS -> SsLogin(client, visitor, rsaKey)
        LoginType.FITNESS -> KtorFitnessLogin(client, visitor, rsaKey)
        else -> null
    }
}

