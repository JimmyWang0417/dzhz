package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.card.CampusCardApiCore
import com.xjtu.toolbox.coupon.CouponProtocol
import com.xjtu.toolbox.fitness.FitnessEndpoint
import com.xjtu.toolbox.fitness.FitnessLoginFlow
import com.xjtu.toolbox.fitness.FitnessWire
import com.xjtu.toolbox.pay.PaymentEndpoint
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.*
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CancellationException
import kotlin.test.*

class CampusLifeOriginsTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val publicKey by lazy {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        Base64.getEncoder().encodeToString(key.public.encoded)
    }

    private fun session(
        type: LoginType,
        handler: suspend MockRequestHandleScope.(String, HttpRequestData) -> HttpResponseData,
    ) = CampusSession(
        Account("fixture", "synthetic", rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis()),
        MfaCoordinator(), CasClient.create(engine = MockEngine { error("unexpected direct request") }),
        gatewayCodec = vpn, networkMode = { SettingsStore.NETWORK_VPN }, allSitesViaWebVpn = true,
        gatewayFactory = { policy ->
            assertEquals(type, assertIs<CampusLifeOrigins>(policy).type)
            CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                assertEquals(WebVpnUrl.INSTITUTION, request.url.host)
                assertTrue(request.url.isHttps)
                val raw = request.url.toString()
                if (raw == WebVpnUrl.LOGIN_URL) respond("gateway")
                else {
                    val logical = assertNotNull(vpn.fromVpnUrl(raw))
                    if (logical == "https://login.xjtu.edu.cn/cas/jwt/publicKey") respond(publicKey)
                    else handler(logical, request)
                }
            })
        },
    )

    private fun MockRequestHandleScope.redirect(target: String) =
        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, vpn.toVpnUrl(target)))

    private fun MockRequestHandleScope.expired() =
        respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "/login"))

    @Test fun eachPolicyAdmitsOnlyItsOwnBusinessPathsAndHeaders() {
        val coupon = CampusLifeOrigins(LoginType.COUPON, vpn)
        val card = CampusLifeOrigins(LoginType.CAMPUS_CARD, vpn)
        val sports = CampusLifeOrigins(LoginType.FITNESS, vpn)
        val targets = mapOf(
            coupon to CouponProtocol.ACTIVATE_URL,
            card to PaymentEndpoint.SELECTION.url,
            sports to FitnessWire.USER_INFO_URL,
        )
        for ((policy, target) in targets) {
            assertTrue(policy.canPost(Url(target)))
            assertNull(policy.header(HttpHeaders.Cookie, "other=fixture"))
            assertNull(policy.header(HttpHeaders.Referrer, "https://outside.invalid/"))
            for (bad in targets.values.filter { it != target } + listOf(
                target + "/other", target.replace("https:", "http:"), target.replace(".cn/", ".cn:444/"),
                target + "?extra=1", target + "/%2f",
            )) {
                assertNull(policy.wire(Url(bad)))
                assertNull(policy.wire(Url(vpn.toVpnUrl(bad))))
                assertFalse(policy.canPost(Url(bad)))
            }
        }
        assertNull(card.header(HttpHeaders.Authorization, "Bearer other"))
        assertNull(sports.header(HttpHeaders.Authorization, "Bearer other"))
        assertNull(coupon.header(HttpHeaders.Authorization, "Basic other"))
        assertNull(coupon.header("synjones-auth", "bearer other"))
        assertFalse(card.canPost(Url(PaymentEndpoint.CODE.url)))
        assertFalse(card.canPost(Url(CampusCardApiCore.CARD_URL)))
        val turnover = CampusCardApiCore.TURNOVER_URL +
            "?size=30&current=1&timeFrom=2026-01-01&timeTo=2026-01-31&synAccessSource=h5"
        assertNotNull(card.wire(Url(turnover)))
        assertNull(card.wire(Url("$turnover&size=1")))
        assertNull(card.wire(Url(turnover.replace("current=1", "current=0"))))
        assertNull(card.wire(Url(turnover.replace("2026-01-31", "2025-12-31"))))
        assertNull(card.wire(Url(turnover.replace("2026-01-31", "2026-02-31"))))
        assertNotNull(coupon.wire(Url(CouponProtocol.tokenUrl("test+code", "student", ""))))
        assertNull(coupon.wire(Url("${CouponProtocol.TOKEN_URL}?code=a&code=b&userType=1&employeeNo=2")))
        assertNull(sports.wire(Url("${FitnessWire.API_V3}/News/getSchoolNoticeList")))
        assertNull(sports.wire(Url("${FitnessWire.LEGACY_API_ROOT}/WpCourse/taskCourse")))
        assertFailsWith<IllegalArgumentException> { CampusLifeOrigins(LoginType.LMS, vpn) }
    }

    @Test fun sportsGatewayUsesTheExactUrlsBuiltByTheSharedFormTransport() {
        val policy = CampusLifeOrigins(LoginType.FITNESS, vpn)
        val fallback = setOf(FitnessEndpoint.YEARS, FitnessEndpoint.SCORE)
        val writes = setOf(FitnessEndpoint.ENROLL, FitnessEndpoint.FAVORITE)
        for (endpoint in FitnessEndpoint.entries) {
            assertEquals(endpoint in writes, FitnessEndpoint.isWrite(endpoint.path))
            for (legacy in listOf(false, true)) {
                val request = FitnessWire.formRequest(endpoint.path, emptyList(), legacy)
                val logical = Url(request.url)
                val valid = legacy == endpoint.legacy || endpoint in fallback
                assertEquals(valid, policy.canPost(logical))
                if (valid) assertEquals(logical, policy.logical(assertNotNull(policy.wire(logical))))
                else assertNull(policy.wire(logical))
                assertNull(policy.wire(Url(request.url + "/other")))
            }
        }
    }

    @Test fun tokenExchangesRejectRedirectsEvenToAnotherApprovedPath() {
        for ((type, source, destination) in listOf(
            Triple(LoginType.CAMPUS_CARD, CampusCardLogin.TOKEN_URL, PaymentEndpoint.SELECTION.url),
            Triple(LoginType.CAMPUS_CARD, CampusCardLogin.USER_URL, CampusCardLogin.LOGIN_URL),
            Triple(LoginType.COUPON, "${CouponProtocol.TOKEN_URL}?code=fixture&userType=&employeeNo=", CouponProtocol.LIST_URL),
        )) {
            val policy = CampusLifeOrigins(type, vpn)
            val url = Url(source)
            val wire = assertNotNull(policy.wire(url))
            assertFailsWith<CasOriginRejected> {
                policy.redirectHeaders(url, wire, headersOf(HttpHeaders.Location, vpn.toVpnUrl(destination)))
            }
        }
    }

    @Test fun couponExchangeRebuildsTheTokenButActivationIsNeverReplayed() = runTest {
        var exchanges = 0
        var reads = 0
        var activations = 0
        val image = "${CouponProtocol.BASE_URL}/images/coupon.png"
        val org = "https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?code=fixture"
        val callback = "${CouponProtocol.RECEIVE_URL}&code=fixture&userType=student&employeeNo=test"
        val session = session(LoginType.COUPON) { url, req ->
            when (url) {
                CouponLogin.buildCouponOAuthUrl() -> redirect(org)
                org -> redirect(callback)
                callback -> respond("landing")
                "${CouponProtocol.TOKEN_URL}?code=fixture&userType=student&employeeNo=test" -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    assertEquals("https://${WebVpnUrl.INSTITUTION}", req.headers[HttpHeaders.Origin])
                    assertEquals(vpn.toVpnUrl(CouponProtocol.RECEIVE_URL), req.headers[HttpHeaders.Referrer])
                    respond("{}", headers = headersOf(HttpHeaders.Authorization, "Bearer fixture-${++exchanges}"))
                }
                CouponProtocol.LIST_URL -> {
                    assertEquals("fixture-$exchanges", req.headers[HttpHeaders.Authorization])
                    if (++reads == 1) expired() else respond("""{"code":200}""")
                }
                image -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    respond(byteArrayOf(1), headers = headersOf(HttpHeaders.ContentType, "image/png"))
                }
                CouponProtocol.ACTIVATE_URL -> {
                    activations++
                    assertEquals("fixture-2", req.headers[HttpHeaders.Authorization])
                    expired()
                }
                else -> error("unexpected coupon URL")
            }
        }
        try {
            fun call(url: String) = CasRequest(url, CouponProtocol.headers, json = "{}")
            assertEquals("""{"code":200}""", session.readCoupon(call(CouponProtocol.LIST_URL), true))
            assertEquals(2, exchanges)
            assertNull(session.readCouponImage(CouponProtocol.LIST_URL))
            assertNull(session.readCouponImage("https://ncard.xjtu.edu.cn/images/coupon.png"))
            assertContentEquals(byteArrayOf(1), session.readCouponImage(image))
            assertFailsWith<AuthExpiredException> { session.activateCoupon(call(CouponProtocol.ACTIVATE_URL)) }
            assertEquals(1, activations)
            assertFalse(session.isSiteReady(LoginType.COUPON))
        } finally { session.close() }
    }

    @Test fun cardTicketAndBearerAreLimitedToTheirOwnRequests() = runTest {
        var tokens = 0
        var reads = 0
        var selections = 0
        val landing = "${CampusCardLogin.BASE_URL}/plat/?ticket=fixture"
        val session = session(LoginType.CAMPUS_CARD) { url, req ->
            if (url != CampusCardLogin.TOKEN_URL) assertNull(req.headers[HttpHeaders.Authorization])
            when (url) {
                CampusCardLogin.LOGIN_URL -> redirect(landing)
                landing -> respond("landing")
                CampusCardLogin.TOKEN_URL -> {
                    assertTrue(req.headers[HttpHeaders.Authorization].orEmpty().startsWith("Basic "))
                    assertNull(req.headers["synjones-auth"])
                    respond("""{"access_token":"fixture-${++tokens}"}""")
                }
                CampusCardLogin.USER_URL -> {
                    assertEquals("bearer fixture-$tokens", req.headers["synjones-auth"])
                    respond("""{"code":200,"data":{"cardAccount":"fixture","name":"fixture","sno":"fixture"}}""")
                }
                CampusCardApiCore.CARD_URL -> {
                    assertEquals("bearer fixture-$tokens", req.headers["synjones-auth"])
                    if (++reads == 1) expired() else respond("""{"code":200}""")
                }
                PaymentEndpoint.SELECTION.url -> {
                    selections++
                    assertEquals(HttpMethod.Post, req.method)
                    assertEquals("bearer fixture-2", req.headers["synjones-auth"])
                    assertEquals(vpn.toVpnUrl(PaymentEndpoint.SELECTION.headers.getValue("Referer")), req.headers["Referer"])
                    expired()
                }
                else -> error("unexpected card URL")
            }
        }
        try {
            assertEquals("fixture", session.readCard(CampusCardApiCore.CARD_URL).account)
            assertEquals(2, tokens)
            assertFailsWith<AuthExpiredException> { session.requestPayment(PaymentEndpoint.SELECTION, "[]", true) }
            assertEquals(1, selections)
        } finally { session.close() }
    }

    @Test fun sportsLandingDoesNotAcceptOtherH5ModulesOrForwardTheToken() {
        val policy = CampusLifeOrigins(LoginType.FITNESS, vpn)
        val launch = FitnessWire.H5_HOME_URL + "?uid=fixture&school_id=s&term_id=t&student_num=n&card_id=c&user_type=2&token=test"
        assertNotNull(FitnessWire.launchOrNull(launch))
        assertNull(FitnessWire.launchOrNull(FitnessWire.H5_HOME_URL))
        assertNotNull(policy.wire(Url(launch)))
        assertEquals(vpn.toVpnUrl(launch.substringBefore('#')), policy.header("Referer", launch))
        assertNull(policy.wire(Url(launch.replace("/pages/index/index", "/pages/other"))))
        assertNull(policy.wire(Url(launch.replace("/h5xajt/", "/other/"))))
        assertNull(policy.header("X-Requested-With", "other"))
        assertNull(policy.header("Origin", "https://other.xjtu.edu.cn"))

        val landing = CasResponse(Url(launch), 200, byteArrayOf(), Headers.Empty)
        var calls = 0
        val flow = FitnessLoginFlow { request ->
            calls++
            if (request.url != FitnessWire.USER_INFO_URL) throw CancellationException("account closed")
            CasResponse(Url(request.url), 200, """{"status":1,"data":{"number":"fixture"}}""".encodeToByteArray(), Headers.Empty)
        }
        assertFailsWith<CancellationException> { flow.finish(landing) }
        assertEquals(2, calls)
    }

    @Test fun sportsUserInfoCannotRedirectOrInitializeLegacyBeforeVerification() = runTest {
        var visits = 0
        var checks = 0
        val session = session(LoginType.FITNESS) { url, _ ->
            when (url) {
                FitnessWire.LOGIN_URL -> {
                    visits++
                    if (visits == 1) respond("incomplete landing")
                    else redirect("${FitnessWire.H5_HOME_URL}?uid=fixture&school_id=s&term_id=t&student_num=n&card_id=c&user_type=2&token=test")
                }
                FitnessWire.USER_INFO_URL -> {
                    checks++
                    redirect(FitnessWire.LOGIN_URL)
                }
                else -> error("unexpected legacy initialization")
            }
        }
        try {
            assertFailsWith<kotlinx.io.IOException> { session.loginSite(LoginType.FITNESS) }
            assertFalse(session.isSiteReady(LoginType.FITNESS))
            assertEquals(2, visits)
            assertEquals(1, checks)
        } finally { session.close() }
    }

    @Test fun sportsUsesTheLaunchLocallyAndDoesNotResendAWrite() = runTest {
        checkSportsWrite(HttpStatusCode.Forbidden, "")
        checkSportsWrite(HttpStatusCode.OK, "当前登录信息失效，请重新登录")
        checkSportsWrite(null, "")
    }

    private suspend fun checkSportsWrite(status: HttpStatusCode?, body: String) {
        var starts = 0
        var writes = 0
        val session = session(LoginType.FITNESS) { url, req ->
            if (req.method == HttpMethod.Post) {
                assertEquals("https://${WebVpnUrl.INSTITUTION}", req.headers[HttpHeaders.Origin])
                val referer = assertNotNull(req.headers[HttpHeaders.Referrer])
                assertFalse('#' in referer || "token=" in referer)
            }
            when (url) {
                FitnessWire.LOGIN_URL -> {
                    starts++
                    redirect("${FitnessWire.H5_HOME_URL}?uid=fixture&school_id=s&term_id=t&student_num=n&card_id=c&nonce=111111&user_type=2&token=fixture")
                }
                FitnessWire.USER_INFO_URL -> respond("""{"status":1,"data":{"number":"fixture"}}""")
                "${FitnessWire.LEGACY_API_ROOT}/Index/checkLogin" -> respond("""{"status":1}""")
                "${FitnessWire.API_V3}/WpCourse/myCourse" -> respond("""{"status":1,"data":[]}""")
                "${FitnessWire.LEGACY_API_ROOT}/fitness/fitnessYear" -> respond("""{"status":1}""")
                "${FitnessWire.API_V3}/WpCourse/taskCourse" -> {
                    writes++
                    if (status == null) expired() else respond(body, status)
                }
                else -> error("unexpected sports URL")
            }
        }
        try {
            assertEquals("[]", session.sportsCall("WpCourse/myCourse", emptyMap(), false, false).toString())
            assertEquals("""{"status":1}""", session.fitnessScoreBody("fitness/fitnessYear", emptyMap(), true))
            assertFailsWith<AuthExpiredException> {
                session.sportsCall("WpCourse/taskCourse", mapOf("course_id" to "fixture"), false, true)
            }
            assertEquals(1, writes)
            assertEquals(1, starts)
        } finally { session.close() }
    }
}
