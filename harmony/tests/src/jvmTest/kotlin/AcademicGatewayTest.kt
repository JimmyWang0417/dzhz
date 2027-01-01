package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.inbox.SchoolInboxEndpoint
import com.xjtu.toolbox.jwapp.JwappEndpoints
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.ywtb.YwtbProfile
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
import kotlin.test.*

class AcademicGatewayTest {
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

    private val landing = "http://jwapp.xjtu.edu.cn/app/index?token=synthetic%2F1+2"
    private val term = "https://jwxt.xjtu.edu.cn/jwapp/sys/wdkb/modules/jshkcb/dqxnxq.do"
    private val qr = "https://login.xjtu.edu.cn/cas/qr"

    private suspend fun withGateway(
        serve: MockRequestHandleScope.(LoginType, HttpRequestData, String) -> HttpResponseData,
        test: suspend (CampusSession) -> Unit,
    ) {
        val session = CampusSession(
            Account("fixture", "synthetic", rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis()),
            MfaCoordinator(),
            CasClient.create(engine = MockEngine { error("forced WebVPN must not send direct requests") }),
            gatewayCodec = vpn,
            networkMode = { SettingsStore.NETWORK_VPN },
            allSitesViaWebVpn = true,
            gatewayFactory = { policy ->
                val type = assertIs<AcademicOrigins>(policy).type
                CasClient.create(isolatedOrigins = policy, engine = MockEngine { request ->
                    assertTrue(request.url.isHttps)
                    assertEquals(WebVpnUrl.INSTITUTION, request.url.host)
                    val wire = request.url.toString()
                    if (wire == WebVpnUrl.LOGIN_URL) {
                        respond("gateway ready")
                    } else {
                        val url = assertNotNull(vpn.fromVpnUrl(wire))
                        assertTrue(url.startsWith("https://"))
                        if (url == "https://login.xjtu.edu.cn/cas/jwt/publicKey") respond(publicKey)
                        else serve(type, request, url)
                    }
                })
            },
        )
        try { test(session) } finally { session.close() }
    }

    @Test fun jwxtFormKeepsItsGatewayRefererAndIsNotReplayed() = runTest {
        var posts = 0
        val referer = "https://jwxt.xjtu.edu.cn/jwapp/sys/kcbcx/*default/index.do"
        withGateway({ type, request, url ->
            assertEquals(LoginType.JWXT, type)
            when (url) {
                XJTULogin.JWXT_URL -> respond("landing")
                term -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(vpn.toVpnUrl(referer), request.headers[HttpHeaders.Referrer])
                    assertEquals("XMLHttpRequest", request.headers["X-Requested-With"])
                    if (++posts == 1) respond("ok")
                    else respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "/login"))
                }
                else -> error("unexpected teaching request")
            }
        }) { session ->
            val request = CasRequest(term, mapOf("Referer" to referer, "X-Requested-With" to "XMLHttpRequest"), emptyList())
            assertEquals("ok", session.requestJwxt(request, false))
            assertTrue(session.browserUsesGateway(LoginType.JWXT))
            assertFailsWith<AuthExpiredException> { session.requestJwxt(request, false) }
            assertFalse(session.browserUsesGateway(LoginType.JWXT))
            assertEquals(2, posts)
        }
    }

    @Test fun jwappOnlyConsumesTheEncodedTokenInMemory() = runTest {
        val wrapped = vpn.toVpnUrl(landing)
        val redirectStatuses = listOf(
            HttpStatusCode.MovedPermanently,
            HttpStatusCode.Found,
            HttpStatusCode.SeeOther,
            HttpStatusCode.TemporaryRedirect,
            HttpStatusCode.PermanentRedirect,
        )
        for (location in listOf(landing, wrapped, Url(wrapped).encodedPathAndQuery, landing.replace("http:", "https:"))) {
            for (redirectStatus in redirectStatuses) {
                var logins = 0
                var reads = 0
                withGateway({ type, request, url ->
                    assertEquals(LoginType.JWAPP, type)
                    when (url) {
                        Url(JwappLogin.JWAPP_URL).toString() -> {
                            assertNull(request.headers[HttpHeaders.Authorization])
                            logins++
                            respond("", redirectStatus, headersOf(HttpHeaders.Location, location))
                        }
                        JwappEndpoints.SCHOOL_TIME, JwappEndpoints.SCORE_DETAIL, JwappEndpoints.TERM_SCORE -> {
                            assertEquals(if (url == JwappEndpoints.SCHOOL_TIME) HttpMethod.Get else HttpMethod.Post, request.method)
                            assertEquals("synthetic%2F1+2", request.headers["Authorization"])
                            if (++reads == 1) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/login"))
                            else respond("ok")
                        }
                        else -> error("unexpected request to a callback or another service")
                    }
                }) { session ->
                    assertEquals("ok", session.readScores(JwappEndpoints.SCHOOL_TIME, null, false))
                    assertEquals("ok", session.readScores(JwappEndpoints.SCORE_DETAIL, "{}", false))
                    assertEquals("ok", session.readScores(JwappEndpoints.TERM_SCORE, "{}", false))
                    assertEquals(2, logins)
                    assertEquals(4, reads)
                }
            }
        }
    }

    @Test fun jwappCodeCallbackUpgradesToHttpsWithoutPlaintextRequests() = runTest {
        checkJwappCallback("http://jwapp.xjtu.edu.cn/app/index?token=synthetic%2Fcode-tok")
        checkJwappCallback("http://jwapp.xjtu.edu.cn/app/mobile?token=synthetic%2Fcode-tok")
    }

    private suspend fun checkJwappCallback(httpToken: String) {
        val authorizesw = "https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?redirect_uri=http://jwapp.xjtu.edu.cn/app/index&code=OC-1&state=1234"
        val httpCode = "http://jwapp.xjtu.edu.cn/app/index?code=SW-123&state=1234"
        val httpsCode = "https://jwapp.xjtu.edu.cn/app/index?code=SW-123&state=1234"
        val wrappedToken = vpn.toVpnUrl(httpToken)
        for (tokenLocation in listOf(httpToken, wrappedToken, Url(wrappedToken).encodedPathAndQuery)) {
            var codeCalls = 0
            withGateway({ type, request, url ->
                assertEquals(LoginType.JWAPP, type)
                assertTrue(url.startsWith("https://"), "Plaintext HTTP must never be sent: $url")
                when (url) {
                    Url(JwappLogin.JWAPP_URL).toString() ->
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, authorizesw))
                    authorizesw ->
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, httpCode))
                    httpsCode -> {
                        codeCalls++
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, tokenLocation))
                    }
                    JwappEndpoints.TERM_SCORE -> {
                        assertEquals("synthetic%2Fcode-tok", request.headers["Authorization"])
                        respond("score-ok")
                    }
                    else -> error("unexpected WebVPN request: $url")
                }
            }) { session ->
                assertEquals("score-ok", session.readScores(JwappEndpoints.TERM_SCORE, "{}", false))
                assertEquals(1, codeCalls)
            }
        }
        // Direct mode also upgrades http://jwapp.../app/index?code=... to https:// with zero plaintext requests.
        var directCodeCalls = 0
        val directSession = CampusSession(
            Account("fixture", "synthetic", rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis()),
            MfaCoordinator(),
            CasClient.create(engine = MockEngine { request ->
                val url = request.url.toString()
                assertTrue(request.url.isHttps, "Direct mode must never send plaintext HTTP: $url")
                when (url) {
                    Url(JwappLogin.JWAPP_URL).toString() ->
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, authorizesw))
                    authorizesw ->
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, httpCode))
                    httpsCode -> {
                        directCodeCalls++
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, httpToken))
                    }
                    JwappEndpoints.TERM_SCORE -> {
                        assertEquals("synthetic%2Fcode-tok", request.headers["Authorization"])
                        respond("direct-score-ok")
                    }
                    else -> error("unexpected direct request: $url")
                }
            }),
        )
        try {
            assertEquals("direct-score-ok", directSession.readScores(JwappEndpoints.TERM_SCORE, "{}", false))
            assertEquals(1, directCodeCalls)
        } finally {
            directSession.close()
        }
    }

    @Test fun ywtbProfileInboxDirectoryAndQrShareOnlyThePortalSession() = runTest {
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"idToken":"fixture"}""".toByteArray())
        val ticket = "https://ywtb.xjtu.edu.cn/?ticket=fixture.$payload"
        val scans = mutableListOf<String>()
        val inbox = SchoolInboxEndpoint.entries.map { it.url }
        withGateway({ type, request, url ->
            assertEquals(LoginType.YWTB, type)
            if (url != Url(YwtbLogin.YWTB_LOGIN_URL).toString() && url != ticket) assertEquals("fixture", request.headers["x-id-token"])
            else assertNull(request.headers["x-id-token"])
            when (url) {
                Url(YwtbLogin.YWTB_LOGIN_URL).toString() -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, vpn.toVpnUrl(ticket)))
                ticket -> respond("ready")
                in inbox -> {
                    assertEquals(HttpMethod.Get, request.method)
                    respond("inbox")
                }
                YwtbProfile.URL -> {
                    assertEquals("PC", request.headers["x-device-info"])
                    assertEquals(vpn.toVpnUrl(YwtbProfile.headers.getValue("Referer")), request.headers[HttpHeaders.Referrer])
                    respond("""{"data":{"attributes":{"userName":"test"}}}""")
                }
                OfficialServicesQuery.URL -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("https://${WebVpnUrl.INSTITUTION}", request.headers[HttpHeaders.Origin])
                    assertEquals(vpn.toVpnUrl(OfficialServicesQuery.headers().getValue("Referer")), request.headers[HttpHeaders.Referrer])
                    assertEquals("h5", request.headers["x-terminal-info"])
                    respond("catalog")
                }
                "$qr/scan/example?locale=zh", "$qr/authorize/example?locale=zh_CN", "$qr/auth/example" -> {
                    scans += url
                    assertTrue(request.headers[HttpHeaders.UserAgent].orEmpty().endsWith(" SuperApp"))
                    if (url == "$qr/auth/example") {
                        assertEquals(HttpMethod.Post, request.method)
                        assertEquals("https://${WebVpnUrl.INSTITUTION}", request.headers[HttpHeaders.Origin])
                        assertEquals(vpn.toVpnUrl("$qr/authorize/example?locale=zh_CN"), request.headers[HttpHeaders.Referrer])
                    } else assertEquals(HttpMethod.Get, request.method)
                    respond("""{"code":0}""")
                }
                else -> error("unexpected portal request")
            }
        }) { session ->
            assertEquals("test", session.fetchProfile().userName)
            for (endpoint in SchoolInboxEndpoint.entries) assertEquals("inbox", session.readSchoolInbox(endpoint, false).body)
            assertEquals("catalog", session.officialServices())
            val scanned = assertIs<CasQrLogin.Result.Scanned>(CasQrLogin.markScanned(session::qrCall, "$qr/scan/example"))
            assertEquals(listOf("$qr/scan/example?locale=zh", "$qr/authorize/example?locale=zh_CN"), scans)
            assertEquals(CasQrLogin.Result.Success, scanned.confirm())
            assertEquals(3, scans.size)
        }
    }

    @Test fun allSharedTeachingEndpointsRoundTripWithTheirDeclaredBodyRules() {
        val teaching = AcademicOrigins(LoginType.JWXT, vpn)
        for (endpoint in JwxtEndpoint.entries) {
            val url = Url(endpoint.url)
            assertSame(endpoint, JwxtEndpoint.resolve(endpoint.url))
            assertEquals(url, teaching.logical(assertNotNull(teaching.wire(url))))
            assertEquals(endpoint.post, teaching.canPost(url))
            assertEquals(endpoint == JwxtEndpoint.REPORT, teaching.wire(Url("$url?sessionID=1")) != null)
        }
    }

    @Test fun logicalSiteAndBodyChecksAlsoApplyToWrappedAddresses() {
        val mobile = AcademicOrigins(LoginType.JWAPP, vpn)
        val teaching = AcademicOrigins(LoginType.JWXT, vpn)
        val portal = AcademicOrigins(LoginType.YWTB, vpn)
        for ((policy, allowed) in listOf(teaching to term, mobile to JwappEndpoints.TERM_SCORE, portal to OfficialServicesQuery.URL)) {
            for (url in listOf(term, JwappEndpoints.TERM_SCORE, OfficialServicesQuery.URL)) {
                assertEquals(url == allowed, policy.canPost(Url(url)))
                assertEquals(url == allowed, policy.logical(Url(vpn.toVpnUrl(url))) != null)
            }
            assertNull(policy.header(HttpHeaders.Cookie, "fixture"))
            assertNull(policy.wire(Url(landing)))
            assertNull(policy.wire(Url(vpn.toVpnUrl(landing))))
            assertNull(policy.wire(Url("$qr/auth/a%2fb")))
            assertFalse(policy.canPost(Url("$qr/scan/example?locale=zh")))
            assertEquals(policy === portal, policy.canPost(Url("$qr/auth/example")))
        }
        assertFalse(mobile.canPost(Url(JwappEndpoints.SCHOOL_TIME)))
        assertNull(mobile.wire(Url(JwappEndpoints.SCORE_DETAIL + "?extra=1")))
        assertNull(teaching.wire(Url(term.replace("dqxnxq", "unrelated"))))
        assertFalse(teaching.canPost(Url(XJTULogin.JWXT_URL)))
        assertFalse(portal.canPost(Url(YwtbProfile.URL)))
        assertNull(portal.wire(Url(OfficialServicesQuery.headers().getValue("Referer"))))
        val login = Url(YwtbLogin.YWTB_LOGIN_URL)
        assertFailsWith<CasOriginRejected> {
            portal.redirectHeaders(login, assertNotNull(portal.wire(login)),
                headersOf(HttpHeaders.Location, vpn.toVpnUrl("$qr/auth/example")))
        }
        assertNull(portal.header(HttpHeaders.Authorization, "fixture"))
        assertNull(mobile.header("x-id-token", "fixture"))
    }

    @Test fun sharedLoginChecksAgreeWithGatewayOnTicketAndTokenDestinations() {
        val portal = AcademicOrigins(LoginType.YWTB, vpn)
        val service = assertNotNull(Url(YwtbLogin.YWTB_LOGIN_URL).parameters["service"])
        val valid = "$service&ticket=fixture"
        assertEquals("fixture", YwtbLogin.landingTicket(Url(valid)))
        assertEquals(Url(valid), portal.logical(Url(vpn.toVpnUrl(valid))))
        val flagged = "$service&redirect=true&ticket=fixture"
        assertEquals("fixture", YwtbLogin.landingTicket(Url(flagged)))
        assertEquals(Url(flagged), portal.logical(Url(vpn.toVpnUrl(flagged))))
        for (bad in listOf(
            "$flagged&redirect=true", "$flagged&path=other", "$flagged&ticket=again",
            flagged.replace("redirect=true", "redirect=https%3A%2F%2Fexample.org"),
            flagged.replace("redirect=true", "redirect=false"),
            flagged.replace("main.html", "other.html"),
            "https://ywtb.xjtu.edu.cn/?redirect=true&ticket=fixture",
            valid.replace("ywtb.", "other."), valid.replace("/?", "/other?"),
            "$valid&ticket=second", "$valid&extra=unknown", "$valid#fragment",
            valid.replace("https:", "http:"), valid.replace("cn/?", "cn:444/?"),
        )) {
            assertNull(YwtbLogin.landingTicket(Url(bad)))
            assertNull(portal.logical(Url(vpn.toVpnUrl(bad))))
        }

        val mobile = AcademicOrigins(LoginType.JWAPP, vpn)
        val secure = landing.replace("http:", "https:")
        assertEquals("synthetic%2F1+2", JwappLogin.landingToken(Url(secure)))
        assertEquals(Url(secure), mobile.logical(Url(vpn.toVpnUrl(secure))))
        for (bad in listOf(secure.replace("/app/", "/other/app/"), "$secure&token=second", "$secure#fragment")) {
            assertNull(JwappLogin.landingToken(Url(bad)))
            assertNull(mobile.logical(Url(vpn.toVpnUrl(bad))))
        }
        assertFalse(JwxtLogin.atSite(Url("https://other.xjtu.edu.cn/?next=${XJTULogin.JWXT_URL}")))
    }

    @Test fun headerValuesComeFromTheSameRequestsAsTheApk() {
        val portal = AcademicOrigins(LoginType.YWTB, vpn)
        val mobile = AcademicOrigins(LoginType.JWAPP, vpn)
        val teaching = AcademicOrigins(LoginType.JWXT, vpn)
        for (headers in listOf(YwtbProfile.headers, OfficialServicesQuery.headers("fixture"))) {
            for ((name, value) in headers) {
                val expected = when (name) {
                    "Origin" -> "https://${WebVpnUrl.INSTITUTION}"
                    "Referer" -> vpn.toVpnUrl(value)
                    else -> value
                }
                assertEquals(expected, portal.header(name.uppercase(), value))
            }
        }
        for (field in listOf("x-terminal-info", "x-device-info", "User-Agent", "X-Requested-With", "Origin")) {
            assertNull(portal.header(field, "unexpected"))
        }
        val (key, value) = CasRequest.AJAX_HEADER
        assertEquals(value, teaching.header(key.lowercase(), value))
        assertNull(teaching.header(key, "unexpected"))
        assertNull(mobile.header(key, value))
        assertEquals("synthetic", mobile.header("authorization", "synthetic"))
        assertNull(teaching.header("authorization", "synthetic"))
        assertNull(teaching.header("x-id-token", "synthetic"))
    }

    @Test fun malformedHttpCallbacksCannotBecomeCredentials() {
        val mobile = AcademicOrigins(LoginType.JWAPP, vpn)
        val source = Url(JwappLogin.JWAPP_URL)
        val mobileLanding = landing.replace("/app/index", "/app/mobile")
        val mobileCode = mobileLanding.replace("token=", "code=")
        assertNull(JwappLogin.codeCallbackHttps(Url(mobileCode)))
        for (location in listOf(
            mobileCode, mobileLanding.replace("/mobile?", "/mobile/other?"),
            "$mobileLanding&token=second", "$mobileLanding#fragment",
            landing.replace("jwapp.", "other."), landing.replace("jwapp.", "user@jwapp."),
            landing.replace("/app/", ":81/app/"), landing.replace("/index?", "/index/other?"),
            vpn.toVpnUrl(landing).replace("https:", "http:"),
            landing.substringBefore('=') + "=", "$landing&token=duplicate", "$landing#fragment",
        )) {
            assertFailsWith<CasOriginRejected> {
                mobile.redirectHeaders(source, assertNotNull(mobile.wire(source)), headersOf(HttpHeaders.Location, location))
            }
        }
    }
}
