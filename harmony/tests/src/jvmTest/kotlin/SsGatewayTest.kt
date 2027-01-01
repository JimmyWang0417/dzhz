package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.account.browserCookieInstalls
import com.xjtu.toolbox.browser.BrowserDestination
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ss.SsActivityEndpoint
import com.xjtu.toolbox.ss.SsActivityRequest
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class SsGatewayTest {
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
    private val cover = "https://ss.xjtu.edu.cn/xsfw/sys/emapcomponent/file/getSingleImageByToken.do?fileToken=fixture&type=3"
    private val image = byteArrayOf(1, 2, 3)
    private val data = """{"name":"a + b"}"""
    private val success = """{"code":0}"""

    private inner class Fixture(
        endpoint: SsActivityEndpoint,
        expire: Int,
        status: HttpStatusCode = HttpStatusCode.Found,
    ) {
        val query = SsActivityRequest(endpoint, data)
        var gateways = 0
        var roles = 0
        var menus = 0
        var forms = 0
        var images = 0
        val session = CampusSession(
            Account("fixture", "synthetic", rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis()),
            MfaCoordinator(),
            CasClient.create(engine = MockEngine { error("unexpected direct SS request") }),
            networkMode = { SettingsStore.NETWORK_VPN },
            allSitesViaWebVpn = true,
            gatewayCodec = vpn,
            gatewayFactory = { policy ->
                assertIs<SsOrigins>(policy)
                CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                    assertTrue(request.url.isHttps)
                    assertEquals(WebVpnUrl.INSTITUTION, request.url.host)
                    val wire = request.url.toString()
                    val url = if (wire == WebVpnUrl.LOGIN_URL) wire else assertNotNull(vpn.fromVpnUrl(wire))
                    if (url == cover || url == query.request.url || url == SsLogin.ROLE_CONFIG || url == SsLogin.MENU_INFO) {
                        assertEquals(vpn.toVpnUrl(SsLogin.APP_INDEX), request.headers[HttpHeaders.Referrer])
                        if (url != cover) {
                            assertEquals(HttpMethod.Post, request.method)
                            assertEquals("XMLHttpRequest", request.headers["X-Requested-With"])
                        }
                    }
                    when (url) {
                        WebVpnUrl.LOGIN_URL -> {
                            gateways++
                            respond("gateway ready", headers = headersOf(HttpHeaders.SetCookie,
                                "wengine_vpn_ticketwebvpn_xjtu_edu_cn=synthetic; Path=/; Secure; HttpOnly"))
                        }
                        "https://login.xjtu.edu.cn/cas/jwt/publicKey" -> respond(publicKey)
                        SsLogin.APP_INDEX -> respond("synthetic landing")
                        SsLogin.ROLE_CONFIG -> {
                            roles++
                            respond(success)
                        }
                        SsLogin.MENU_INFO -> {
                            menus++
                            assertEquals(menus, roles)
                            respond(success, headers = headersOf(HttpHeaders.SetCookie,
                                "fixture_ss=$menus; Path=/; Secure; HttpOnly"))
                        }
                        query.request.url -> {
                            val body = assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString()
                            assertEquals("data=$data", URLDecoder.decode(body, Charsets.UTF_8))
                            assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "fixture_ss=$menus")
                            if (++forms <= expire) respond("", status, headersOf(HttpHeaders.Location, "/login"))
                            else respond(success)
                        }
                        cover -> {
                            images++
                            assertEquals(HttpMethod.Get, request.method)
                            assertContains(request.headers[HttpHeaders.Cookie].orEmpty(), "fixture_ss=$menus")
                            respond(image, headers = headersOf(HttpHeaders.ContentType, "image/png"))
                        }
                        else -> error("unexpected gateway request")
                    }
                })
            },
        )
    }

    @Test fun aReadOnlyPostRenewsOnceAndTheCoverSharesTheRenewedGatewaySession() = runTest {
        with(Fixture(SsActivityEndpoint.LIST, expire = 1)) {
            try {
                assertEquals(200 to success, session.activityCall(query))
                assertEquals(2, forms)
                assertTrue(session.browserUsesGateway(LoginType.SS))
                assertNull(session.activityCover("https://outside.invalid/cover.jpg", SsLogin.APP_INDEX))
                assertNull(session.activityCover(cover, "https://outside.invalid/"))
                assertNull(session.activityCover(SsActivityEndpoint.APPLY.url, SsLogin.APP_INDEX))
                assertEquals(0, images)
                assertContentEquals(image, session.activityCover(cover, SsLogin.APP_INDEX))
                assertEquals(1, images)
                assertEquals(2, gateways)
                assertEquals(2, menus)
            } finally { session.close() }
        }
    }

    @Test fun onlyTheSelectedGroupRegistrationReceivesTheActivityGatewayTicket() = runTest {
        with(Fixture(SsActivityEndpoint.LIST, expire = 0)) {
            try {
                val page = BrowserDestination(SsActivityApi.detailWebUrl("a + b/1"), "")
                assertEquals(LoginType.SS, page.site)
                val target = page.resolve(true, vpn).url
                assertTrue(session.browserCookieInstalls(target, BrowserLoginScope.SCHOOL_LINK).isEmpty())
                session.activityCall(query)
                fun handoff() = BrowserSessionHandoff(target, { true }) {
                    session.browserCookieInstalls(target, BrowserLoginScope.SCHOOL_LINK)
                }
                val other = handoff()
                assertTrue(other.consume(vpn.toVpnUrl(SsActivityApi.detailWebUrl("other"))).isEmpty())
                assertTrue(other.consume(target).isEmpty())
                val selected = handoff()
                val install = selected.consume(target).single()
                assertTrue(selected.consume(target).isEmpty())
                assertEquals(vpn.toVpnUrl(SsLogin.APP_INDEX), install.url)
                assertTrue(install.line.startsWith("wengine_vpn_ticketwebvpn_xjtu_edu_cn=synthetic;"))
                for (bad in listOf(target.substringBefore('#'), "$target&next=other", vpn.toVpnUrl(cover),
                    vpn.toVpnUrl(SsLogin.MENU_INFO), WebVpnUrl.LOGIN_URL)) {
                    assertTrue(session.browserCookieInstalls(bad, BrowserLoginScope.SCHOOL_LINK).isEmpty())
                }
                assertTrue(session.browserCookieInstalls(target, BrowserLoginScope.TARGET_ONLY).isEmpty())
                assertEquals(1, gateways)
                assertEquals(1, forms)
            } finally { session.close() }
        }
    }

    @Test fun repeatedReadExpiryDiscardsTheSessionWithoutAThirdAttempt() = runTest {
        with(Fixture(SsActivityEndpoint.DETAIL, expire = 2)) {
            try {
                assertFailsWith<AuthExpiredException> { session.activityCall(query) }
                assertEquals(2, forms)
                assertEquals(2, gateways)
                assertEquals(2, menus)
                assertFalse(session.isSiteReady(LoginType.SS))
            } finally { session.close() }
        }
    }

    @Test fun gatewayRedirectNeverReplaysAnActivityMutation() = runTest {
        for (endpoint in listOf(SsActivityEndpoint.CHECK, SsActivityEndpoint.APPLY,
            SsActivityEndpoint.CANCEL, SsActivityEndpoint.SIGN)) {
            for (status in listOf(HttpStatusCode.TemporaryRedirect, HttpStatusCode.PermanentRedirect)) {
                with(Fixture(endpoint, expire = 1, status = status)) {
                    try {
                        assertFailsWith<AuthExpiredException> { session.activityCall(query) }
                        assertEquals(1, forms)
                        assertEquals(1, gateways)
                        assertEquals(1, menus)
                        assertFalse(session.isSiteReady(LoginType.SS))
                        assertFalse(session.browserUsesGateway(LoginType.SS))
                    } finally { session.close() }
                }
            }
        }
    }
}
