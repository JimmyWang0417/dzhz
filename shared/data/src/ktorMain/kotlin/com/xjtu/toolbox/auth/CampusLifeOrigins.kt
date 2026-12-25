package com.xjtu.toolbox.auth

import com.xjtu.toolbox.card.CampusCardApiCore
import com.xjtu.toolbox.coupon.CouponProtocol
import com.xjtu.toolbox.fitness.FitnessEndpoint
import com.xjtu.toolbox.fitness.FitnessWire
import com.xjtu.toolbox.pay.PaymentEndpoint
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import kotlinx.datetime.LocalDate

/** 虽然共用同一网关域名，但每个站点仍拥有独立的策略与 Cookie 存储。 */
internal class CampusLifeOrigins(val type: LoginType, vpn: WebVpnCodec) : RestrictedCasOrigins(vpn) {
    init {
        require(type == LoginType.COUPON || type == LoginType.CAMPUS_CARD || type == LoginType.FITNESS)
    }

    override fun acceptsSite(url: Url): Boolean {
        if (url.host == CampusOAuth.HOST) return acceptsOAuth(url)
        return when (type) {
            LoginType.COUPON -> acceptsCoupon(url)
            LoginType.CAMPUS_CARD -> acceptsCard(url)
            LoginType.FITNESS -> acceptsFitness(url)
            else -> false
        }
    }

    private fun acceptsOAuth(url: Url): Boolean = when (type) {
        LoginType.COUPON -> url.encodedPath == CampusOAuth.AUTHORIZE_SW
        LoginType.CAMPUS_CARD -> CampusOAuth.isAuthorization(url.encodedPath)
        else -> false
    }

    private fun acceptsCoupon(url: Url): Boolean =
        url.host == couponHost && (
            url.encodedPath == receivePath || acceptsCouponImage(url) || canPostSite(url)
            )

    private fun acceptsCard(url: Url): Boolean {
        if (url.host != CampusCardLogin.HOST || url.fragment.isNotEmpty()) return false
        val target = url.toString()
        val hasTicket = url.encodedPath == "/plat/" && !url.parameters.getAll("ticket")?.singleOrNull().isNullOrBlank()
        return target in cardTargets ||
            url.encodedPath == "/berserker-auth/cas/login" ||
            hasTicket ||
            isTurnover(url)
    }

    private fun acceptsFitness(url: Url): Boolean {
        val target = url.toString()
        return FitnessWire.isLoginPage(url) ||
            target == FitnessWire.LEGACY_REFERER ||
            FitnessEndpoint.accepts(target)
    }

    override fun canPostSite(url: Url): Boolean = when (type) {
        LoginType.COUPON -> url.toString() in couponForms || isCouponExchange(url)
        LoginType.CAMPUS_CARD -> url.toString() == CampusCardLogin.TOKEN_URL ||
            url.toString() == PaymentEndpoint.SELECTION.url
        LoginType.FITNESS -> FitnessEndpoint.accepts(url.toString())
        else -> false
    }

    override fun header(name: String, value: String): String? {
        if (name.equals(HttpHeaders.Referrer, true)) {
            // 体育 H5 启动链接把会话放在 fragment 中，绝不作为请求头发送。
            return super.header(name, value.substringBefore('#'))
        }
        if (name.equals(HttpHeaders.Origin, true)) return originHeader(value)
        val allowed = when (type) {
            LoginType.COUPON -> isCouponHeader(name, value)
            LoginType.CAMPUS_CARD -> isCardHeader(name, value)
            LoginType.FITNESS -> CasRequest.isAjaxHeader(name, value)
            else -> false
        }
        return value.takeIf { allowed && it.none(Char::isISOControl) }
    }

    private fun originHeader(value: String): String? {
        val matchCoupon = type == LoginType.COUPON && value == CouponProtocol.BASE_URL
        val matchFitness = type == LoginType.FITNESS && value == FitnessWire.ORIGIN
        return WebVpnUrl.GATEWAY_ORIGIN.takeIf { matchCoupon || matchFitness }
    }

    private fun isCouponHeader(name: String, value: String): Boolean {
        val auth = name.equals(HttpHeaders.Authorization, true) &&
            value.isNotEmpty() && value.none(Char::isWhitespace)
        val language = name.equals(HttpHeaders.AcceptLanguage, true)
        val preset = CouponProtocol.headers.any { (key, expected) -> name.equals(key, true) && value == expected }
        return auth || language || preset
    }

    private fun isCardHeader(name: String, value: String): Boolean = when {
        name.equals(HttpHeaders.Authorization, true) -> CampusCardLogin.isTokenAuthorization(value)
        name.equals("synjones-auth", true) -> value.startsWith("bearer ")
        else -> PaymentEndpoint.CODE.headers.any { (key, expected) -> name.equals(key, true) && value == expected }
    }

    override fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers {
        // 这些登录调用运行在自动跟随重定向的 CAS 客户端上，绝不透传其凭据。
        if (source.toString() == CampusCardLogin.TOKEN_URL || source.toString() == CampusCardLogin.USER_URL ||
            source.toString().startsWith(CouponProtocol.TOKEN_URL + "?")
        ) throw CasOriginRejected()
        return super.redirectHeaders(source, wireSource, headers)
    }

    companion object {
        private val couponHost = Url(CouponProtocol.BASE_URL).host
        private val receivePath = Url(CouponProtocol.RECEIVE_URL).encodedPath
        private val couponForms = setOf(CouponProtocol.LIST_URL, CouponProtocol.DETAIL_URL, CouponProtocol.ACTIVATE_URL)
        private fun isCouponExchange(url: Url): Boolean {
            val code = url.parameters["code"]?.takeIf { it.isNotBlank() } ?: return false
            val type = url.parameters["userType"] ?: return false
            val number = url.parameters["employeeNo"] ?: return false
            return url.toString() == CouponProtocol.tokenUrl(code, type, number)
        }
        private val image = Regex("""/(?:[a-z0-9_~-]+/)*[a-z0-9_~.-]+\.(?:jpe?g|png|gif|webp|avif)""", RegexOption.IGNORE_CASE)
        fun acceptsCouponImage(url: Url): Boolean = url.isCasOrigin() && url.host == couponHost &&
            url.fragment.isEmpty() && image.matches(url.encodedPath)

        private val cardTargets = setOf(
            CampusCardLogin.LOGIN_URL, CampusCardLogin.TOKEN_URL, CampusCardLogin.USER_URL,
            CampusCardApiCore.CARD_URL, PaymentEndpoint.CODE.headers.getValue("Referer"),
        ) + PaymentEndpoint.entries.map { it.url }
        private fun isTurnover(url: Url): Boolean {
            if (!url.toString().startsWith(CampusCardApiCore.TURNOVER_URL + "?")) return false
            val from = url.parameters["timeFrom"]?.takeIf { it.length == 10 } ?: return false
            val to = url.parameters["timeTo"]?.takeIf { it.length == 10 } ?: return false
            val page = url.parameters["current"]?.toIntOrNull() ?: return false
            val size = url.parameters["size"]?.toIntOrNull() ?: return false
            val expected = runCatching {
                CampusCardApiCore.turnoverUrl(LocalDate.parse(from), LocalDate.parse(to), page, size)
            }.getOrNull()
            return url.toString() == expected
        }
    }
}
