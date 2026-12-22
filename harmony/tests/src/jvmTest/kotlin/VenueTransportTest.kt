package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.venue.*
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.browserCookieInstalls
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class VenueTransportTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val policy = VenueOrigins(vpn)
    private val root = VenueLogin.BASE_URL
    private val list = "$root/web/product/productData.html"
    private val cancel = "$root/web/order/delorder.html"

    @Test fun venueAndTextbookUseTheLoginFlowsActualEndpoints() {
        val textbook = TextbookOrigins()
        val sessions = listOf(policy, textbook, QmsOrigins(vpn))
        for (session in sessions) {
            for (endpoint in CasEndpoint.entries) {
                val url = Url(endpoint.url)
                assertNotNull(session.wire(url))
                assertEquals(endpoint.acceptsBody, session.canPost(url))
            }
            for (flow in MFAFlow.entries) {
                val phone = Url("https://${XJTULogin.CAS_HOST}${flow.phonePath}?state=fixture")
                assertNotNull(session.wire(phone))
                assertFalse(session.canPost(phone))
            }
            assertNull(session.wire(Url("https://login.xjtu.edu.cn/cas/unrelated")))
            assertFalse(session.canPost(Url("https://login.xjtu.edu.cn/cas/jwt/publicKey")))
        }
    }

    @Test fun everyVenueRequestUsesItsDeclaredMethodAndGateway() {
        for (endpoint in VenueEndpoint.entries) {
            val url = Url(endpoint.url)
            assertEquals(url, policy.logical(assertNotNull(policy.wire(url))))
            assertEquals(endpoint.post, policy.canPost(url))
            val form = listOf("fixture" to "test")
            val request = CasRequest(endpoint.url, form = form.takeIf { endpoint.post })
            VenueOrigins.checkBusinessRequest(request)
            assertEquals(!endpoint.post, VenueEndpoint.canReplay(request))
            assertFailsWith<IllegalArgumentException> {
                VenueOrigins.checkBusinessRequest(CasRequest(endpoint.url, form = form.takeUnless { endpoint.post }))
            }
        }
    }

    @Test fun replayRequiresAKnownReadEndpointAndNoBody() {
        assertTrue(VenueEndpoint.canReplay(CasRequest(VenueEndpoint.products(2))))
        assertFalse(VenueEndpoint.canReplay(CasRequest(cancel)))
        assertFalse(VenueEndpoint.canReplay(CasRequest(list, form = emptyList())))
        assertFalse(VenueEndpoint.canReplay(CasRequest(list, json = "{}")))
        assertFalse(VenueEndpoint.canReplay(CasRequest("$root/unknown")))
    }

    @Test fun gatewayLimitsTheDestinationAndWriteMethods() {
        for (target in listOf(list, cancel, "$root/gen", VenueLogin.VENUE_OAUTH_URL)) {
            val wire = assertNotNull(policy.wire(Url(target)))
            assertTrue(wire.isHttps)
            assertEquals(WebVpnUrl.INSTITUTION, wire.host)
            assertEquals(target, policy.logical(wire).toString())
        }
        for (bad in listOf(list.replace(":8080", ":8081"), "$root/other", "$root/web/%2f",
            "http://login.xjtu.edu.cn/cas/login", "https://portal.chaoxing.com/sso",
            "https://other.xjtu.edu.cn/web/index.html", "https://org.xjtu.edu.cn/other")) {
            assertNull(policy.wire(Url(bad)))
            assertNull(policy.wire(Url(vpn.toVpnUrl(bad))))
        }
        assertNull(policy.wire(Url(root)))
        assertNull(policy.header("Origin", "http://outside.test"))
        assertFalse(policy.canPost(Url(list)))
        assertTrue(policy.canPost(Url(cancel)))
        assertFailsWith<IllegalArgumentException> { VenueOrigins.checkBusinessRequest(CasRequest(cancel)) }
        assertFailsWith<IllegalArgumentException> { VenueOrigins.checkBusinessRequest(CasRequest(list, mapOf("Cookie" to "fake"))) }
        assertFailsWith<IllegalArgumentException> { VenueOrigins.checkBusinessRequest(CasRequest(list, form = emptyList())) }
    }

    @Test fun venuePhoneVerificationUsesOnlyTheSharedCasEndpoints() = runTest {
        val login = "https://login.xjtu.edu.cn"
        val phone = "/attest/api/guard/securephone"
        val sent = mutableListOf<String>()
        val client = CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
            assertEquals(WebVpnUrl.INSTITUTION, request.url.host)
            assertEquals(HttpMethod.Post, request.method)
            sent += assertNotNull(vpn.fromVpnUrl(request.url.toString()))
            respond("{}")
        })
        try {
            for (path in listOf("/cas/login", "/cas/mfa/detect")) {
                assertTrue(policy.canPost(Url(login + path)))
            }
            for (path in listOf("/cas/jwt/publicKey", "/cas/mfa/initByType/securephone?state=fixture",
                "/cas/sec/initByType/securephone?state=fixture")) {
                val url = Url(login + path)
                assertEquals(url, policy.logical(assertNotNull(policy.wire(url))))
                assertFailsWith<CasOriginRejected> { client.exchange(CasRequest(url.toString(), json = "{}")) }
            }
            for (bad in listOf(
                "$login/cas/other", "$login/cas/mfa/initByType/email", "$login$phone/send/other",
                "$login$phone/valid/", "$login$phone/reset", "$login$phone/%2fsend",
                "$login$phone/send?state=fixture", "$login$phone/valid#fragment",
                "https://org.xjtu.edu.cn$phone/send", "http://login.xjtu.edu.cn$phone/send",
                "https://login.xjtu.edu.cn:444$phone/valid", "$root$phone/valid",
            )) {
                assertNull(policy.wire(Url(bad)))
                assertNull(policy.wire(Url(vpn.toVpnUrl(bad))))
                assertFalse(policy.canPost(Url(bad)))
            }
            assertNull(policy.wire(Url("https://user@login.xjtu.edu.cn$phone/send")))
            val endpoints = listOf("$login$phone/send", "$login$phone/valid")
            for (endpoint in endpoints) client.exchange(CasRequest(endpoint, json = "{}"))
            assertEquals(endpoints, sent)
        } finally { client.close() }
    }

    @Test fun orderTransportUsesGatewayHeadersAndNeverFollowsAWriteRedirect() = runTest {
        var count = 0
        val client = CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
            count++
            assertEquals("https://" + WebVpnUrl.INSTITUTION, request.headers[HttpHeaders.Origin])
            assertEquals(vpn.toVpnUrl("$root/web/product/show.html?id=1"), request.headers[HttpHeaders.Referrer])
            assertEquals(vpn.toVpnUrl("$root/web/order/tobook.html"), request.url.toString())
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, VenueLogin.VENUE_OAUTH_URL))
        })
        try {
            assertFailsWith<kotlinx.io.IOException> {
                client.exchange(CasRequest("$root/web/order/tobook.html",
                    mapOf("Referer" to "$root/web/product/show.html?id=1", "Origin" to root),
                    form = listOf("param" to "{}")))
            }
            assertEquals(1, count)
        } finally { client.close() }
    }

    @Test fun orderHandoffOnlyReadsTheLoggedInVenueTicketForTheExactGatewayEntry() = runTest {
        val entry = vpn.toVpnUrl(VenueLogin.VENUE_OAUTH_URL)
        val ticket = "wengine_vpn_ticketwebvpn_xjtu_edu_cn"
        var requests = 0
        val ordinary = CasClient.create(engine = MockEngine {
            requests++
            respond("", headers = headersOf(HttpHeaders.SetCookie, "$ticket=ordinary; Path=/; Secure; HttpOnly"))
        })
        val owner = CampusSession(Account("fixture", "fixture", rsaPublicKey = publicKey,
            rsaKeyTime = System.currentTimeMillis()), MfaCoordinator(), ordinary,
            venueClientFactory = {
                CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                    requests++
                    when (vpn.fromVpnUrl(request.url.toString()) ?: request.url.toString()) {
                        WebVpnUrl.LOGIN_URL -> respond("gateway", headers = headersOf(HttpHeaders.SetCookie to listOf(
                            "$ticket=venue; Path=/; Secure; HttpOnly",
                            "TGC=other; Path=/; Secure; HttpOnly",
                            "SESSION=business; Path=/; Secure; HttpOnly",
                        )))
                        "https://login.xjtu.edu.cn/cas/jwt/publicKey" -> respond(publicKey)
                        VenueLogin.VENUE_OAUTH_URL -> respond("", HttpStatusCode.Found,
                            headersOf(HttpHeaders.Location, vpn.toVpnUrl("$root/web/index.html")))
                        "$root/web/index.html" -> respond("<input id='userno' value='fixture'>")
                        cancel -> respond("USERNOTLOGINYET")
                        else -> error("unexpected venue request")
                    }
                })
            })
        try {
            ordinary.exchange(CasRequest(entry), followRedirects = false)
            assertTrue(owner.officialBrowserCookies(entry).single().startsWith("$ticket=ordinary;"))
            assertTrue(owner.venueBrowserCookies(entry).isEmpty())
            assertEquals(1, requests)
            owner.loginSite(LoginType.VENUE)
            val afterLogin = requests
            for (wrong in listOf(
                VenueLogin.VENUE_OAUTH_URL, WebVpnUrl.LOGIN_URL, vpn.toVpnUrl("$root/web/index.html"),
                vpn.toVpnUrl("$root/web/pay/show.html?id=fixture"), "$entry&extra=1", "$entry#fragment",
                entry.replace("appId=1659", "appId=1"), entry.replace("https://", "http://"),
                entry.replace(WebVpnUrl.INSTITUTION, "login.xjtu.edu.cn"),
            )) assertTrue(owner.venueBrowserCookies(wrong).isEmpty())
            assertEquals(listOf("$ticket=venue; Path=/; Secure; HttpOnly; SameSite=Strict"),
                owner.venueBrowserCookies(entry))
            val install = owner.browserCookieInstalls(entry, BrowserLoginScope.VENUE_ORDER).single()
            assertEquals(entry, install.url)
            assertTrue(install.line.startsWith("$ticket=venue;"))
            assertEquals(afterLogin, requests)
            assertFailsWith<AuthExpiredException> {
                owner.venueRequest(CasRequest(cancel, form = listOf("orderid" to "fixture")))
            }
            assertTrue(owner.venueBrowserCookies(entry).isEmpty())
            assertEquals(afterLogin + 1, requests)
        } finally { owner.close() }
        assertFailsWith<CancellationException> { owner.venueBrowserCookies(entry) }
        Unit
    }

    private val publicKey by lazy {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        Base64.getEncoder().encodeToString(key.public.encoded)
    }

    @Test fun relativeVenueRedirectNeverLeavesTheHttpsGateway() = runTest {
        val seen = mutableListOf<String>()
        val client = CasClient.create(isolatedOrigins = policy, engine = MockEngine { req ->
            assertTrue(req.url.isHttps)
            assertEquals(WebVpnUrl.INSTITUTION, req.url.host)
            val target = assertNotNull(vpn.fromVpnUrl(req.url.toString()))
            seen += target
            when (target) {
                list -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/web/index.html"))
                "$root/web/index.html" -> respond("ok")
                else -> error("Unexpected request")
            }
        })
        try {
            assertEquals("ok", client.exchange(CasRequest(list)).casText())
            assertEquals(listOf(list, "$root/web/index.html"), seen)
        } finally { client.close() }
    }

    @Test fun readsRenewOnlyOnceButExpiredWritesNeverRepeat() = runTest {
        checkRenewal(HttpStatusCode.OK, "USERNOTLOGINYET", vpn.toVpnUrl("$root/web/login/pre.html"), VenueEndpoint.BOOK.url)
        checkRenewal(HttpStatusCode.Forbidden, "", "/web/login/pre.html")
    }

    private suspend fun checkRenewal(status: HttpStatusCode, body: String, redirect: String, writeUrl: String = cancel) {
        var reads = 0
        var writes = 0
        var signIns = 0
        val encoded = publicKey
        val owner = CampusSession(Account("fixture", "fixture", rsaPublicKey = encoded,
            rsaKeyTime = System.currentTimeMillis()), MfaCoordinator(),
            CasClient.create(engine = MockEngine { error("must not use the ordinary session") }),
            venueClientFactory = {
                CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                    assertTrue(request.url.isHttps)
                    assertEquals(WebVpnUrl.INSTITUTION, request.url.host)
                    when (val url = vpn.fromVpnUrl(request.url.toString()) ?: request.url.toString()) {
                        WebVpnUrl.LOGIN_URL -> respond("gateway")
                        "https://login.xjtu.edu.cn/cas/jwt/publicKey" -> respond(encoded)
                        VenueLogin.VENUE_OAUTH_URL -> {
                            signIns++
                            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, vpn.toVpnUrl("$root/web/index.html")))
                        }
                        "$root/web/index.html" -> respond("<input id='userno' value='fixture'>")
                        list -> if (++reads == 1) respond(body, status) else respond("[]")
                        writeUrl -> {
                            assertEquals(HttpMethod.Post, request.method)
                            writes++
                            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, redirect))
                        }
                        else -> error("unexpected fixture route: " + Url(url).encodedPath)
                    }
                })
            })
        try {
            assertEquals("[]", owner.venueRequest(CasRequest(list)).casText())
            assertEquals(2, reads)
            assertEquals(2, signIns)
            assertFailsWith<AuthExpiredException> {
                owner.venueRequest(CasRequest(writeUrl, form = listOf("fixture" to "value")))
            }
            assertEquals(1, writes)
            assertFalse(owner.isSiteReady(LoginType.VENUE))
        } finally { owner.close() }
    }

    private fun api(exchange: suspend (CasRequest) -> VenueResponse) =
        VenueApiCore(exchange, { 1L }, { String(it, charset("GBK")) })

    @Test fun noticeAndEncodingMatchTheOriginalVenueResponses() = runTest {
        val garbled = String("场馆".toByteArray(charset("GBK")), Charsets.ISO_8859_1)
        val source = api { VenueResponse(200, """[{"id":"1","name":"$garbled"}]""") }
        assertEquals("场馆", source.fetchVenueList().single().name)
        assertTrue(source.paymentUrl("a +号").endsWith("a+%2B%E5%8F%B7"))
        val closed = api { VenueResponse(200, "<title>未开放 &amp; 请稍后再试</title>", "text/html") }
        assertEquals("未开放 & 请稍后再试", assertFailsWith<RuntimeException> { closed.fetchVenueList() }.message)
    }

    @Test fun optionalOccupiedSlotsDoNotSwallowCancellation() = runTest {
        val source = api {
            if ("findLockArea" in it.url) throw CancellationException()
            VenueResponse(200, """{"object":[]}""")
        }
        assertFailsWith<CancellationException> { source.fetchAvailableSlots(1, "2026-01-01") }
    }

    @Test fun malformedSuccessfulResponsesRequireOrderConfirmationWithoutResubmission() = runTest {
        for (body in listOf("", "{}", "<html>unavailable</html>", "{")) {
            var writes = 0
            val source = api { writes++; VenueResponse(200, body) }
            val result = source.submitBooking(1, PendingOrder("{}"), "fixture", "{}")
            assertEquals(1, writes)
            assertFalse(result.success)
            assertTrue(result.outcomeUnknown)
            assertTrue("我的订单" in result.message)
        }
        val denied = api { VenueResponse(200, """{"result":"100","message":"验证码有误"}""") }
        val rejection = denied.submitBooking(1, PendingOrder("{}"), "fixture", "{}")
        assertFalse(rejection.outcomeUnknown)
        assertFalse(rejection.success)
        val accepted = api { VenueResponse(200, """{"object":{"orderid":"fixture"}}""") }
        assertTrue(accepted.submitBooking(1, PendingOrder("{}"), "fixture", "{}").success)
    }

    @Test fun unknownBookingOutcomeDoesNotResubmit() = runTest {
        var writes = 0
        val source = api {
            VenueOrigins.checkBusinessRequest(it)
            assertEquals(root, it.headers["Origin"])
            assertEquals("https://" + WebVpnUrl.INSTITUTION, policy.header("Origin", root))
            writes++
            VenueResponse(502, "")
        }
        val result = source.submitBooking(1, PendingOrder("{}"), "fixture", "{}")
        assertFalse(result.success)
        assertTrue(result.outcomeUnknown)
        assertEquals(1, writes)
        assertTrue("我的订单" in result.message)
    }
}
