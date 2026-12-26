package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.coupon.CouponProtocol
import com.xjtu.toolbox.fitness.FitnessWire
import com.xjtu.toolbox.iclassface.IclassfaceLogin
import com.xjtu.toolbox.jiaocai.JiaocaiLogin
import com.xjtu.toolbox.lms.LmsIndexProfile
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import java.security.KeyPairGenerator
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class CampusWarmupTest {
    private val vpn = CampusWebVpnCodec(::webVpnAesCfb128)

    @Test
    fun warmupProbesEightAddedSitesFailClosedWithoutStartingLogin() = runBlocking<Unit> {
        val clock = TestTimeSource()
        val calls = mutableListOf<String>()
        var mode = "ok"
        var lmsState = ""
        val fitnessLaunch =
            "${FitnessWire.H5_HOME_URL}?uid=u1&school_id=s1&term_id=t1&student_num=n1&card_id=c1&nonce=123456&user_type=2&token=fit-tok"
        val handler: suspend MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> HttpResponseData =
            { req ->
                val rawUrl = req.url.toString()
                val logicalUrl = if (req.url.host == WebVpnUrl.INSTITUTION &&
                    !WebVpnUrl.isGatewayRoot(req.url.encodedPath) &&
                    !rawUrl.startsWith(CampusSession.LIBRARY_GATEWAY)
                ) {
                    vpn.fromVpnUrl(rawUrl) ?: rawUrl
                } else rawUrl
                val parsed = Url(logicalUrl)
                when {
                    logicalUrl == PUBLIC_KEY_URL -> respond(publicKey)
                    logicalUrl == CAS_LOGIN -> respond(
                        "fixture",
                        headers = headersOf(HttpHeaders.SetCookie, "TGC=synthetic; Path=/cas; Secure; HttpOnly"),
                    )
                    logicalUrl == WEBVPN_LOGIN_URL -> respond(
                        "gateway",
                        headers = headersOf(
                            HttpHeaders.SetCookie,
                            "wengine_vpn_ticketwebvpn_xjtu_edu_cn=synthetic-vpn; Path=/; Secure; HttpOnly",
                        ),
                    )
                    logicalUrl == XJTULogin.JWXT_URL -> respond("jwxt home")
                    logicalUrl == JwxtEndpoint.CURRENT_USER.url -> {
                        calls += "jwxt"
                        assertEquals(HttpMethod.Get, req.method)
                        when (mode) {
                            "ok" -> respond("""{"datas":{"userGroups":[{"roleId":"r1","currentRole":true}]}}""")
                            "500" -> respond("server error", HttpStatusCode.InternalServerError)
                            else -> respond("<html>login</html>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
                        }
                    }
                    logicalUrl == "${com.xjtu.toolbox.library.LibraryPages.BASE_URL}/seat/" ||
                        rawUrl == "${CampusSession.LIBRARY_GATEWAY}/seat/" -> {
                        calls += "library"
                        assertEquals(HttpMethod.Get, req.method)
                        when (mode) {
                            "ok" -> respond("<div class=\"btn-group\">座位</div>")
                            "500" -> respond("bad gateway", HttpStatusCode.BadGateway)
                            else -> redirect(WEBVPN_LOGIN_URL)
                        }
                    }
                    logicalUrl.startsWith(LmsLogin.AUTH_URL) -> {
                        lmsState = parsed.parameters["state"].orEmpty()
                        redirect("${LmsLogin.REDIRECT_URI}?code=c1&state=$lmsState")
                    }
                    logicalUrl == LmsLogin.REDIRECT_URI + "?code=c1&state=$lmsState" -> respond("callback")
                    logicalUrl == LmsLogin.TOKEN_URL -> respond("""{"access_token":"lms-access"}""")
                    logicalUrl == LmsLogin.SESSION_URL -> respond(
                        "{}",
                        headers = headersOf(LmsLogin.SESSION_HEADER, "lms-session"),
                    )
                    logicalUrl == "${LmsLogin.BASE_URL}/${LmsIndexProfile.PROFILE}" -> {
                        calls += "lms"
                        assertEquals(HttpMethod.Get, req.method)
                        when (mode) {
                            "ok" -> respond("""{"id":42,"name":"fixture"}""")
                            "500" -> respond("err", HttpStatusCode.InternalServerError)
                            else -> respond("""{"id":0}""")
                        }
                    }
                    logicalUrl == FitnessWire.LOGIN_URL -> redirect(fitnessLaunch)
                    logicalUrl == FitnessWire.USER_INFO_URL -> respond("""{"status":1,"data":{"number":"n1"}}""")
                    logicalUrl == "${FitnessWire.LEGACY_API_ROOT}/Index/checkLogin" -> {
                        calls += "fitness"
                        assertEquals(HttpMethod.Post, req.method)
                        when (mode) {
                            "ok" -> respond("""{"status":1}""")
                            "500" -> respond("err", HttpStatusCode.ServiceUnavailable)
                            else -> respond("""{"status":0,"msg":"登录信息失效"}""")
                        }
                    }
                    logicalUrl == VenueLogin.VENUE_OAUTH_URL -> redirect(VenueBrowserLinks.HOME)
                    logicalUrl == VenueBrowserLinks.HOME -> respond("""<input name="userno" value="u1">""")
                    logicalUrl == VenueEndpoint.products(1) -> {
                        calls += "venue"
                        assertEquals(HttpMethod.Get, req.method)
                        when (mode) {
                            "ok" -> respond("""[{"id":1}]""")
                            "500" -> respond("err", HttpStatusCode.InternalServerError)
                            else -> respond("USERNOTLOGINYET")
                        }
                    }
                    logicalUrl == CouponLogin.buildCouponOAuthUrl() -> redirect(COUPON_RECEIVE)
                    logicalUrl == COUPON_RECEIVE -> respond("callback")
                    logicalUrl.startsWith(CouponProtocol.TOKEN_URL) -> respond("""{"token":"eyJsynthetic.coupon.tok"}""")
                    logicalUrl == CouponProtocol.LIST_URL -> {
                        calls += "coupon"
                        assertEquals(HttpMethod.Post, req.method)
                        assertEquals("eyJsynthetic.coupon.tok", req.headers[HttpHeaders.Authorization])
                        when (mode) {
                            "ok" -> respond("""{"code":200,"data":{"list":[]}}""")
                            "500" -> respond("err", HttpStatusCode.InternalServerError)
                            else -> respond("""{"code":401,"msg":"登录过期"}""")
                        }
                    }
                    logicalUrl == IclassfaceLogin.LOGIN_URL -> redirect(IclassfaceLogin.FACE_DETECT_URL)
                    logicalUrl == IclassfaceLogin.FACE_DETECT_URL -> {
                        calls += "iclassface"
                        when (mode) {
                            "ok" -> respond("<html>face detect</html>")
                            "500" -> respond("err", HttpStatusCode.InternalServerError)
                            else -> redirect(CAS_LOGIN)
                        }
                    }
                    logicalUrl == JiaocaiLogin.ENTRY -> respond("jiaocai ready")
                    logicalUrl.startsWith("${JiaocaiLogin.BASE}/engine2/search/search-list") -> {
                        calls += "jiaocai"
                        assertEquals(HttpMethod.Get, req.method)
                        when (mode) {
                            "ok" -> respond("""{"data":{"dataList":[]}}""")
                            "500" -> respond("err", HttpStatusCode.InternalServerError)
                            else -> respond("<html>cas login</html>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
                        }
                    }
                    else -> error("unexpected request: $logicalUrl (raw=$rawUrl)")
                }
            }
        val mockEngine = MockEngine(handler)
        val client = CasClient.create(engine = mockEngine)
        var textbookClient: CasClient? = null
        val session = CampusSession(
            account = Account("fixture", "synthetic", fpVisitorId = "fixture"),
            mfa = MfaCoordinator(),
            client = client,
            textbookClientFactory = { viaVpn ->
                CasClient.create(engine = mockEngine, isolatedOrigins = TextbookOrigins(if (viaVpn) vpn else null))
                    .also { textbookClient = it }
            },
            venueClientFactory = {
                CasClient.create(engine = mockEngine, isolatedOrigins = VenueOrigins(vpn))
            },
            libraryClientFactory = {
                CasClient.create(engine = mockEngine, isolatedOrigins = LibraryOrigins(vpn))
            },
            gatewayCodec = vpn,
            gatewayFactory = { origins -> CasClient.create(engine = mockEngine, isolatedOrigins = origins) },
            validationClock = clock,
            networkMode = { SettingsStore.NETWORK_DIRECT },
        )
        val sites = listOf(
            LoginType.JWXT,
            LoginType.LIBRARY,
            LoginType.LMS,
            LoginType.FITNESS,
            LoginType.VENUE,
            LoginType.COUPON,
            LoginType.ICLASSFACE,
            LoginType.JIAOCAI,
        )
        try {
            // Unauthenticated sites never trigger login in either mode.
            sites.forEach {
                session.warmExistingSite(it)
                session.warmExistingSite(it, renewOnMiss = true)
            }
            assertTrue(calls.isEmpty())

            // Authenticate all 8 sites; ignore login calls.
            sites.forEach { session.loginSite(it, interactive = false) }
            calls.clear()

            // Fresh sessions are skipped.
            sites.forEach { session.warmExistingSite(it) }
            assertTrue(calls.isEmpty())

            // Expired window without tickets sends no probe (Venue and Library hold a WebVPN ticket from ensureGateway).
            clock += 5.minutes
            (sites - setOf(LoginType.VENUE, LoginType.LIBRARY)).forEach { session.warmExistingSite(it) }
            assertTrue(calls.isEmpty())

            // Seed direct TGC (shared client + isolated textbook jar) and WebVPN ticket.
            client.exchange(CasRequest(CAS_LOGIN), followRedirects = false)
            client.exchange(CasRequest(WEBVPN_LOGIN_URL), followRedirects = false)
            checkNotNull(textbookClient).exchange(CasRequest(CAS_LOGIN), followRedirects = false)
            calls.clear()
            mode = "fail"

            // Probe-only mode fails closed without removing binding or triggering login.
            val venueProbeSites = sites - LoginType.VENUE
            venueProbeSites.forEach {
                session.warmExistingSite(it, renewOnMiss = false)
                assertFalse(session.recentlyValidated(it), it.name)
                assertTrue(session.isSiteReady(it), it.name)
            }
            assertEquals(listOf("jwxt", "library", "lms", "fitness", "coupon", "iclassface", "jiaocai"), calls)

            // 5xx is inconclusive even with renewOnMiss = true (binding kept, no re-login).
            calls.clear()
            mode = "500"
            venueProbeSites.forEach {
                session.warmExistingSite(it, renewOnMiss = true)
                assertFalse(session.recentlyValidated(it), it.name)
                assertTrue(session.isSiteReady(it), it.name)
            }
            assertEquals(listOf("jwxt", "library", "lms", "fitness", "coupon", "iclassface", "jiaocai"), calls)

            // Valid probes renew validation window and skip repeat probes within 5 minutes.
            calls.clear()
            mode = "ok"
            venueProbeSites.forEach {
                session.warmExistingSite(it, renewOnMiss = false)
                assertTrue(session.recentlyValidated(it), it.name)
                session.warmExistingSite(it, renewOnMiss = false)
            }
            assertEquals(listOf("jwxt", "library", "lms", "fitness", "coupon", "iclassface", "jiaocai"), calls)

            // Venue probe with its own gateway ticket works end-to-end.
            calls.clear()
            mode = "fail"
            session.warmExistingSite(LoginType.VENUE, renewOnMiss = false)
            assertFalse(session.recentlyValidated(LoginType.VENUE))
            assertTrue(session.isSiteReady(LoginType.VENUE))
            assertEquals(listOf("venue"), calls)

            calls.clear()
            mode = "ok"
            session.warmExistingSite(LoginType.VENUE, renewOnMiss = false)
            assertTrue(session.recentlyValidated(LoginType.VENUE))
            assertEquals(listOf("venue"), calls)
        } finally {
            session.close()
        }
    }

    @Test
    fun silentRenewOnMissSucceedsWithTicketAndNeverPromptsMfa() = runBlocking<Unit> {
        val clock = TestTimeSource()
        var ssLogins = 0
        var probeOk = false
        var requireMfa = false
        var mfaPrompts = 0
        val mfa = MfaCoordinator().also { coord ->
            coord.attachMfaHost()
        }
        val engine = MockEngine { req ->
            when (req.url.toString()) {
                PUBLIC_KEY_URL -> respond(publicKey)
                CAS_LOGIN -> respond(
                    "fixture",
                    headers = headersOf(HttpHeaders.SetCookie, "TGC=synthetic; Path=/cas; Secure; HttpOnly"),
                )
                SsLogin.APP_INDEX -> {
                    ssLogins++
                    if (requireMfa) respond(SAFETY_FORM) else respond("ss index")
                }
                SsLogin.ROLE_CONFIG, SsLogin.MENU_INFO -> respond("""{"code":0}""")
                SsLogin.MY_APPLICATIONS_URL -> {
                    if (probeOk) respond("""{"code":0}""") else redirect(CAS_LOGIN)
                }
                else -> error("unexpected request: ${req.url}")
            }
        }
        val client = CasClient.create(engine = engine)
        val session = CampusSession(
            Account("warmup-renew", "synthetic-pass", fpVisitorId = "fixture"),
            mfa,
            client,
            validationClock = clock,
            networkMode = { SettingsStore.NETWORK_DIRECT },
        )
        try {
            session.loginSite(LoginType.SS, interactive = false)
            assertEquals(2, ssLogins)
            client.exchange(CasRequest(CAS_LOGIN), followRedirects = false)
            clock += 5.minutes
            // Probe fails, TGC exists -> silent non-interactive re-login succeeds.
            session.warmExistingSite(LoginType.SS, renewOnMiss = true)
            assertEquals(4, ssLogins) // initial login (2) + silent renew (2)
            assertTrue(session.isSiteReady(LoginType.SS))
            assertTrue(session.recentlyValidated(LoginType.SS))

            // Probe fails again, silent renewal encounters Safety Verify -> swallowed, no MFA request emitted.
            clock += 5.minutes
            requireMfa = true
            probeOk = false
            session.warmExistingSite(LoginType.SS, renewOnMiss = true)
            if (mfa.activeMfaRequest.value != null) mfaPrompts++
            assertEquals(0, mfaPrompts)
            assertNull(mfa.activeMfaRequest.value)
            assertFalse(session.isSiteReady(LoginType.SS))
            assertFalse(session.recentlyValidated(LoginType.SS))

            // When CasGate blocks the credential, even warmUp does not send login traffic.
            val blocked = Account("warmup-blocked", "bad-pass", fpVisitorId = "fixture")
            CasGate.markRejected(blocked.accountId, blocked.password)
            var blockedHits = 0
            val blockedSession = CampusSession(
                blocked,
                MfaCoordinator(),
                CasClient.create(engine = MockEngine { req ->
                    blockedHits++
                    respond("cas", headers = headersOf(HttpHeaders.SetCookie, "TGC=synthetic; Path=/cas; Secure; HttpOnly"))
                }),
                networkMode = { SettingsStore.NETWORK_DIRECT },
            )
            try {
                blockedSession.warmUp(listOf(LoginType.SS))
                assertEquals(0, blockedHits)
            } finally {
                blockedSession.close()
                CasGate.forgetRejected(blocked.accountId)
            }
        } finally {
            session.close()
        }
    }

    @Test
    fun webVpnKeepAliveRunsOnlyOffCampusWithActiveTicketAndSilentlyRenews() = runBlocking<Unit> {
        val clock = TestTimeSource()
        var mode = SettingsStore.NETWORK_DIRECT
        var gatewayState = "alive"
        var gatewayProbes = 0
        var casLogins = 0
        var mfaSendCalled = false
        val mfa = MfaCoordinator()
        val client = CasClient.create(engine = MockEngine { req ->
            val url = req.url.toString()
            when {
                url == PUBLIC_KEY_URL -> respond(publicKey)
                url == WEBVPN_LOGIN_URL -> {
                    gatewayProbes++
                    when (gatewayState) {
                        "alive" -> redirect("https://${WebVpnUrl.INSTITUTION}/")
                        "expired", "mfa" -> redirect(CAS_LOGIN)
                        else -> respond("gateway root", headers = headersOf(
                            HttpHeaders.SetCookie,
                            "wengine_vpn_ticketwebvpn_xjtu_edu_cn=synthetic-vpn; Path=/; Secure; HttpOnly",
                        ))
                    }
                }
                url == "https://${WebVpnUrl.INSTITUTION}/" -> respond(
                    "portal home",
                    headers = headersOf(
                        HttpHeaders.SetCookie,
                        "wengine_vpn_ticketwebvpn_xjtu_edu_cn=synthetic-vpn; Path=/; Secure; HttpOnly",
                    ),
                )
                url == CAS_LOGIN -> {
                    casLogins++
                    if (gatewayState == "mfa") {
                        respond(SAFETY_FORM)
                    } else {
                        gatewayState = "alive"
                        redirect("https://${WebVpnUrl.INSTITUTION}/login?ticket=ST-1")
                    }
                }
                url == "https://${WebVpnUrl.INSTITUTION}/login?ticket=ST-1" -> respond(
                    "portal home",
                    headers = headersOf(
                        HttpHeaders.SetCookie,
                        "wengine_vpn_ticketwebvpn_xjtu_edu_cn=renewed-vpn; Path=/; Secure; HttpOnly",
                    ),
                )
                req.url.encodedPath.contains("securephone/send") -> {
                    mfaSendCalled = true
                    error("SMS must not be sent during silent keep-alive")
                }
                else -> error("unexpected request: $url")
            }
        })
        val session = CampusSession(
            Account("warmup-vpn", "synthetic-pass", fpVisitorId = "fixture"),
            mfa,
            client,
            gatewayCodec = vpn,
            validationClock = clock,
            networkMode = { mode },
        )
        try {
            // No ticket yet -> skipped even in WebVPN mode.
            mode = SettingsStore.NETWORK_VPN
            session.keepAliveWebVpn()
            assertEquals(0, gatewayProbes)

            // Seed active ticket on client.
            client.exchange(CasRequest("https://${WebVpnUrl.INSTITUTION}/"), followRedirects = false)

            // On-campus mode skips WebVPN keep-alive.
            mode = SettingsStore.NETWORK_DIRECT
            session.keepAliveWebVpn()
            assertEquals(0, gatewayProbes)

            // Off-campus with alive ticket -> probes once, skips duplicate within 5 minutes.
            mode = SettingsStore.NETWORK_VPN
            session.keepAliveWebVpn()
            assertEquals(1, gatewayProbes)
            session.keepAliveWebVpn()
            assertEquals(1, gatewayProbes)

            // After 5 minutes, expired ticket triggers silent non-interactive renewal.
            clock += 5.minutes
            gatewayState = "expired"
            session.keepAliveWebVpn()
            assertEquals(1, casLogins)
            assertFalse(mfaSendCalled)
            assertNull(mfa.activeMfaRequest.value)

            // After another 5 minutes, MFA challenge during keep-alive is swallowed silently.
            clock += 5.minutes
            gatewayState = "mfa"
            session.keepAliveWebVpn()
            assertEquals(2, casLogins)
            assertFalse(mfaSendCalled)
            assertNull(mfa.activeMfaRequest.value)
        } finally {
            session.close()
        }
    }

    private fun MockRequestHandleScope.redirect(url: String) =
        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, url))

    private companion object {
        const val CAS_LOGIN = "https://login.xjtu.edu.cn/cas/login?service=synthetic"
        const val PUBLIC_KEY_URL = "https://login.xjtu.edu.cn/cas/jwt/publicKey"
        const val WEBVPN_LOGIN_URL = WebVpnUrl.LOGIN_URL
        const val COUPON_RECEIVE = "${CouponProtocol.RECEIVE_URL}&code=c1&userType=1&employeeNo=n1"
        const val SAFETY_FORM = """<title>Safety Verify</title><form id="fm1">
            <input name="execution" value="synthetic">
            <input name="secState" value="synthetic">
            <input name="_eventId" value="submit">
            </form>"""

        val publicKey by lazy {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(key.public.encoded)
        }
    }
}
