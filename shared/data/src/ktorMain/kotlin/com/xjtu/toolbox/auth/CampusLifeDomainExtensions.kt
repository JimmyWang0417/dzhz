package com.xjtu.toolbox.auth

import com.xjtu.toolbox.card.CampusCardContract
import com.xjtu.toolbox.pay.PaymentEndpoint
import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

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
    override suspend fun createLogin(
        type: LoginType,
        transport: suspend (origins: (WebVpnCodec) -> RestrictedCasOrigins, jar: LoginType) -> CasClient,
        visitor: String,
        rsaKey: String?,
        identity: XJTULogin.AccountType,
    ): XJTULogin? = AcademicDomainsExtension.createLogin(type, transport, visitor, rsaKey, identity)
        ?: createCampusLifeLogin(type, transport, visitor, rsaKey)

    private suspend fun createCampusLifeLogin(
        type: LoginType,
        transport: suspend (origins: (WebVpnCodec) -> RestrictedCasOrigins, jar: LoginType) -> CasClient,
        visitor: String,
        rsaKey: String?,
    ): XJTULogin? = when (type) {
        LoginType.CAMPUS_CARD -> CampusCardLogin(transport({ CampusLifeOrigins(type, it) }, type), visitor)
        LoginType.COUPON -> CouponLogin(transport({ CampusLifeOrigins(type, it) }, type), visitor, rsaKey)
        LoginType.SS -> SsLogin(transport(::SsOrigins, type), visitor, rsaKey)
        LoginType.FITNESS -> KtorFitnessLogin(transport({ CampusLifeOrigins(type, it) }, type), visitor, rsaKey)
        else -> null
    }

    override fun isSiteLoginEntry(site: XJTULogin, url: Url): Boolean =
        AcademicDomainsExtension.isSiteLoginEntry(site, url)

    override fun isSiteAuthFailure(type: LoginType, site: XJTULogin, code: Int, text: String): Boolean =
        AcademicDomainsExtension.isSiteAuthFailure(type, site, code, text) ||
            (type == LoginType.CAMPUS_CARD && isCampusCardAuthFailure(text))

    override fun prepareRequest(site: XJTULogin, original: CasRequest, sameOriginOnly: Boolean): CasRequest {
        if (site !is CampusCardLogin) return original
        val isGet = original.form == null && original.json == null
        val payment = PaymentEndpoint.entries.firstOrNull { it.url == original.url }
        require(isGet || payment == PaymentEndpoint.SELECTION)
        val auth = site.makeAuthRequest(original.url).request
        return if (payment == null) auth else {
            require(sameOriginOnly)
            CasRequest(payment.url, auth.headers + payment.headers, json = original.json)
        }
    }
}

/** 仅按校园卡接口顶层业务码与提示文本判定会话是否失效。 */
internal fun isCampusCardAuthFailure(text: String): Boolean {
    if (!text.trimStart().startsWith('{')) return false
    val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return false
    return when (CampusCardContract.businessCode(root)) {
        "401" -> true
        "200" -> false
        else -> (root["message"] as? JsonPrimitive)?.contentOrNull
            ?.let(CampusCardContract::isAuthFailureBody) == true
    }
}
