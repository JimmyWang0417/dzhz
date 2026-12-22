package com.xjtu.toolbox.auth

import com.xjtu.toolbox.card.CampusCardApiCore
import com.xjtu.toolbox.coupon.CouponProtocol
import com.xjtu.toolbox.fitness.FitnessEndpoint
import com.xjtu.toolbox.fitness.FitnessWire
import com.xjtu.toolbox.pay.PaymentEndpoint
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.*
import kotlinx.datetime.LocalDate

/** Each site gets its own policy and cookie jar even though all requests use one gateway host. */
internal class CampusLifeOrigins(val type: LoginType, vpn: WebVpnCodec) : RestrictedCasOrigins(vpn) {
    init {
        require(type == LoginType.COUPON || type == LoginType.CAMPUS_CARD || type == LoginType.FITNESS)
    }

    override fun acceptsSite(url: Url): Boolean {
        if (url.host == CampusOAuth.HOST) return when (type) {
            LoginType.COUPON -> url.encodedPath == CampusOAuth.AUTHORIZE_SW
            LoginType.CAMPUS_CARD -> CampusOAuth.isAuthorization(url.encodedPath)
            else -> false
        }
        val target = url.toString()
        return when (type) {
            LoginType.COUPON -> url.host == couponHost && (
                url.encodedPath == receivePath || acceptsCouponImage(url) || canPostSite(url))
            LoginType.CAMPUS_CARD -> url.host == CampusCardLogin.HOST && url.fragment.isEmpty() && (
                target in cardTargets || url.encodedPath == "/berserker-auth/cas/login" ||
                    (url.encodedPath == "/plat/" && !url.parameters.getAll("ticket")?.singleOrNull().isNullOrBlank()) ||
                    isTurnover(url))
            LoginType.FITNESS -> FitnessWire.isLoginPage(url) ||
                target == FitnessWire.LEGACY_REFERER || FitnessEndpoint.accepts(target)
            else -> false
        }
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
            // The fitness H5 launch stores the session in a fragment. Never send it as a header.
            return super.header(name, value.substringBefore('#'))
        }
        if (name.equals(HttpHeaders.Origin, true)) {
            return when {
                type == LoginType.COUPON && value == CouponProtocol.BASE_URL ||
                    type == LoginType.FITNESS && value == FitnessWire.ORIGIN -> WebVpnUrl.GATEWAY_ORIGIN
                else -> null
            }
        }
        val allowed = when (type) {
            LoginType.COUPON -> (name.equals(HttpHeaders.Authorization, true) &&
                value.isNotEmpty() && value.none(Char::isWhitespace)) ||
                name.equals(HttpHeaders.AcceptLanguage, true) ||
                CouponProtocol.headers.any { (key, expected) -> name.equals(key, true) && value == expected }
            LoginType.CAMPUS_CARD -> when {
                name.equals(HttpHeaders.Authorization, true) -> CampusCardLogin.isTokenAuthorization(value)
                name.equals("synjones-auth", true) -> value.startsWith("bearer ")
                else -> PaymentEndpoint.CODE.headers.any { (key, expected) -> name.equals(key, true) && value == expected }
            }
            LoginType.FITNESS -> CasRequest.isAjaxHeader(name, value)
            else -> false
        }
        return value.takeIf { allowed && it.none(Char::isISOControl) }
    }

    override fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers {
        // These login calls use the redirect-following CAS client. Never forward their proof.
        if (source.toString() == CampusCardLogin.TOKEN_URL || source.toString() == CampusCardLogin.USER_URL ||
            source.toString().startsWith(CouponProtocol.TOKEN_URL + "?")) throw CasOriginRejected()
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
