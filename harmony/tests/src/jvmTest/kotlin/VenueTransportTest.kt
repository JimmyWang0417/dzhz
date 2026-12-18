package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.venue.*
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

    @Test fun readsRenewOnlyOnceButExpiredWritesNeverRepeat() = runTest {
        var reads = 0
        var writes = 0
        var signIns = 0
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val encoded = Base64.getEncoder().encodeToString(key.public.encoded)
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
                        list -> if (++reads == 1) respond("USERNOTLOGINYET") else respond("[]")
                        cancel -> {
                            assertEquals(HttpMethod.Post, request.method)
                            writes++
                            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, vpn.toVpnUrl("$root/web/login/pre.html")))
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
                owner.venueRequest(CasRequest(cancel, form = listOf("orderid" to "fixture")))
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
        assertEquals(1, writes)
        assertTrue("我的订单" in result.message)
    }
}
