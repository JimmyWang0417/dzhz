package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.BrowserCookieInstall
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.account.browserCookieInstalls
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LmsBrowserCookiesTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(
                if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"),
                IvParameterSpec(key),
            )
        }.doFinal(bytes)
    }

    private val publicKey by lazy {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        Base64.getEncoder().encodeToString(key.public.encoded)
    }

    private val lmsNewCourse = "${LmsLogin.BASE_URL}/course/12"
    private val lmsH5Homework = "https://lms-h5.xjtu.edu.cn/course/44114/homework/1711640"
    private val casLogin = "https://${XJTULogin.CAS_HOST}/cas/login"
    private val legacyCasLogin = "https://cas.xjtu.edu.cn/cas/login"
    private val ticketName = "wengine_vpn_ticketwebvpn_xjtu_edu_cn"

    private fun account() = Account(
        accountId = "fixture",
        password = "synthetic",
        fpVisitorId = "fixture",
        rsaPublicKey = publicKey,
        rsaKeyTime = System.currentTimeMillis(),
    )

    @Test
    fun directLmsWebExportsServerIssuedSessionAndCasIssuersWithoutForcingH5Session() = runTest {
        var authorizeCalls = 0
        val client = CasClient.create(engine = MockEngine { request ->
            val url = request.url
            when {
                url.toString().substringBefore('?') == LmsLogin.AUTH_URL -> {
                    authorizeCalls++
                    val state = requireNotNull(url.parameters["state"])
                    respond(
                        "",
                        HttpStatusCode.Found,
                        headersOf(
                            HttpHeaders.Location to listOf("${LmsLogin.REDIRECT_URI}?code=synthetic&state=$state"),
                            HttpHeaders.SetCookie to listOf("SESSION=identity; Path=/; Secure; HttpOnly"),
                        ),
                    )
                }
                url.encodedPath == "/auth/callback" -> respond("callback")
                url == Url(LmsLogin.TOKEN_URL) -> respond("""{"access_token":"synthetic-token"}""")
                url == Url(LmsLogin.SESSION_URL) -> respond(
                    "",
                    headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-session"),
                )
                url == Url(lmsNewCourse) -> respond(
                    "course",
                    headers = headersOf(HttpHeaders.SetCookie, "session=server-session; Path=/; Secure; HttpOnly"),
                )
                url == Url(casLogin) -> respond(
                    "",
                    headers = headersOf(HttpHeaders.SetCookie to listOf("TGC=cas-tgc; Path=/cas; Secure; HttpOnly")),
                )
                url == Url(legacyCasLogin) -> respond(
                    "",
                    headers = headersOf(HttpHeaders.SetCookie to listOf("TGC=legacy-tgc; Path=/cas; Secure; HttpOnly")),
                )
                else -> error("Unexpected request: $url")
            }
        })
        val session = CampusSession(account(), MfaCoordinator(), client, gatewayCodec = vpn)
        try {
            // Unauthenticated LMS must never leak another site's CAS ticket.
            client.exchange(CasRequest(casLogin), followRedirects = false)
            client.exchange(CasRequest(legacyCasLogin), followRedirects = false)
            assertTrue(session.lmsBrowserCookies(lmsNewCourse).isEmpty())
            assertTrue(session.browserCookieInstalls(lmsH5Homework, BrowserLoginScope.LMS_WEB).isEmpty())

            session.loginSite(LoginType.LMS, interactive = false)
            // Note: LmsLogin.postLogin calls casSaveSessionCookie (which strips BROWSER_ISSUER if
            // POST /next/api/login also returned Set-Cookie). A subsequent server Set-Cookie keeps it.
            client.exchange(CasRequest(lmsNewCourse), followRedirects = false)
            assertEquals(1, authorizeCalls)

            val identityOrigin = "https://identity1.xjtu.edu.cn/"
            val newInstalls = session.browserCookieInstalls("$lmsNewCourse#tools", BrowserLoginScope.LMS_WEB)
            assertEquals(
                listOf(
                    lmsNewCourse to "session=server-session; Path=/; Secure; HttpOnly; SameSite=Strict",
                    casLogin to "TGC=cas-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict",
                    legacyCasLogin to "TGC=legacy-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict",
                    identityOrigin to "SESSION=identity; Path=/; Secure; HttpOnly; SameSite=Lax",
                ),
                newInstalls.map { it.url to it.line },
            )
            assertTrue(newInstalls.none { "server-session" in it.toString() || "cas-tgc" in it.toString() || "identity" in it.toString() })

            val h5Installs = session.lmsBrowserCookies("$lmsH5Homework#submit")
            assertEquals(
                listOf(
                    casLogin to "TGC=cas-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict",
                    legacyCasLogin to "TGC=legacy-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict",
                    identityOrigin to "SESSION=identity; Path=/; Secure; HttpOnly; SameSite=Lax",
                ),
                h5Installs.map { it.url to it.line },
            )

            // Direct LMS session must refuse WebVPN-wrapped LMS destinations.
            assertTrue(session.lmsBrowserCookies(vpn.toVpnUrl(lmsNewCourse)).isEmpty())
            assertTrue(session.lmsBrowserCookies(vpn.toVpnUrl(lmsH5Homework)).isEmpty())
            // Non-LMS origins and malformed URLs are rejected.
            for (bad in listOf(
                "http://lms-new.xjtu.edu.cn/course/12",
                "http://lms-h5.xjtu.edu.cn/course/12",
                "HTTPS://lms-new.xjtu.edu.cn/course/12",
                "https://lms-new.xjtu.edu.cn:8443/course/12",
                "https://user@lms-new.xjtu.edu.cn/course/12",
                "https://@lms-h5.xjtu.edu.cn/course/12",
                "https://lms-new.xjtu.edu.cn.example.org/course/12",
                "https://evil.lms-new.xjtu.edu.cn/course/12",
                "https://lms.xjtu.edu.cn/course/12",
                "https://jwxt.xjtu.edu.cn/",
                "https://ss.xjtu.edu.cn/",
                casLogin,
                "https://lms-new.xjtu.edu.cn/course/12\r\n",
                "https://lms-new.xjtu.edu.cn\\evil",
            )) {
                assertTrue(session.lmsBrowserCookies(bad).isEmpty(), bad)
                assertTrue(session.browserCookieInstalls(bad, BrowserLoginScope.LMS_WEB).isEmpty(), bad)
            }
        } finally {
            session.close()
        }
        assertFailsWith<CancellationException> { session.lmsBrowserCookies(lmsNewCourse) }
    }

    @Test
    fun directLmsWithoutSetCookieDoesNotForgeSessionCookie() = runTest {
        val client = CasClient.create(engine = MockEngine { request ->
            val url = request.url
            when {
                url.toString().substringBefore('?') == LmsLogin.AUTH_URL -> {
                    val state = requireNotNull(url.parameters["state"])
                    respond(
                        "",
                        HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, "${LmsLogin.REDIRECT_URI}?code=synthetic&state=$state"),
                    )
                }
                url.encodedPath == "/auth/callback" -> respond("callback")
                url == Url(LmsLogin.TOKEN_URL) -> respond("""{"access_token":"synthetic-token"}""")
                url == Url(LmsLogin.SESSION_URL) -> respond(
                    "",
                    headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-header-only"),
                )
                url == Url(casLogin) -> respond(
                    "",
                    headers = headersOf(HttpHeaders.SetCookie, "TGC=header-tgc; Path=/cas; Secure; HttpOnly"),
                )
                else -> error("Unexpected request: $url")
            }
        })
        val session = CampusSession(account(), MfaCoordinator(), client, gatewayCodec = vpn)
        try {
            client.exchange(CasRequest(casLogin), followRedirects = false)
            session.loginSite(LoginType.LMS, interactive = false)
            val installs = session.browserCookieInstalls(lmsNewCourse, BrowserLoginScope.LMS_WEB)
            assertEquals(listOf(casLogin to "TGC=header-tgc; Path=/cas; Secure; HttpOnly; SameSite=Strict"),
                installs.map { it.url to it.line })
        } finally {
            session.close()
        }
    }

    @Test
    fun gatewayLmsWebUsesOnlyIsolatedGatewayTicketAndCanonicalWebVpnUrls() = runTest {
        val ordinary = CasClient.create(engine = MockEngine { request ->
            when (request.url.toString()) {
                WebVpnUrl.LOGIN_URL -> respond(
                    "ordinary",
                    headers = headersOf(HttpHeaders.SetCookie, "$ticketName=ordinary; Path=/; Secure; HttpOnly"),
                )
                else -> error("Unexpected ordinary request: ${request.url}")
            }
        })
        val policy = LearningOrigins(LoginType.LMS, vpn)
        val gatewayTargetNew = vpn.toVpnUrl(lmsNewCourse)
        val gatewayTargetH5 = vpn.toVpnUrl("$lmsH5Homework#submit")
        val gatewayTarget443 = vpn.toVpnUrl("https://lms-new.xjtu.edu.cn:443/course/12")
        val session = CampusSession(
            account = account(),
            mfa = MfaCoordinator(),
            client = ordinary,
            gatewayCodec = vpn,
            allSitesViaWebVpn = true,
            networkMode = { com.xjtu.toolbox.settings.SettingsStore.NETWORK_VPN },
            gatewayFactory = { origins ->
                check(origins.throughVpn)
                CasClient.create(isolatedOrigins = origins, engine = MockEngine { request ->
                    val raw = vpn.fromVpnUrl(request.url.toString()) ?: request.url.toString()
                    when {
                        request.url == Url(WebVpnUrl.LOGIN_URL) -> respond(
                            "gateway",
                            headers = headersOf(
                                HttpHeaders.SetCookie to listOf(
                                    "$ticketName=lms-gateway; Path=/; Secure; HttpOnly",
                                    "TGC=not-gateway; Path=/; Secure; HttpOnly",
                                    "session=not-gateway; Path=/; Secure; HttpOnly",
                                ),
                            ),
                        )
                        raw.substringBefore('?') == LmsLogin.AUTH_URL -> {
                            val state = requireNotNull(Url(raw).parameters["state"])
                            respond(
                                "",
                                HttpStatusCode.Found,
                                headersOf(HttpHeaders.Location, vpn.toVpnUrl("${LmsLogin.REDIRECT_URI}?code=s&state=$state")),
                            )
                        }
                        Url(raw).encodedPath == "/auth/callback" -> respond("callback")
                        raw == LmsLogin.TOKEN_URL -> respond("""{"access_token":"synthetic-token"}""")
                        raw == LmsLogin.SESSION_URL -> respond(
                            "",
                            headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-session"),
                        )
                        else -> error("Unexpected gateway request: $raw")
                    }
                })
            },
        )
        try {
            ordinary.exchange(CasRequest(WebVpnUrl.LOGIN_URL), followRedirects = false)
            // Unauthenticated LMS must not reuse the ordinary gateway ticket.
            assertTrue(session.lmsBrowserCookies(gatewayTargetNew).isEmpty())

            session.loginSite(LoginType.LMS, interactive = false)

            val newInstall = session.browserCookieInstalls(gatewayTargetNew, BrowserLoginScope.LMS_WEB).single()
            assertEquals(gatewayTargetNew, newInstall.url)
            assertEquals("$ticketName=lms-gateway; Path=/; Secure; HttpOnly; SameSite=Strict", newInstall.line)
            assertTrue(BrowserCookieInstall.forIssuer(gatewayTargetNew, "TGC=bad") == null)

            val h5Install = session.lmsBrowserCookies(gatewayTargetH5).single()
            assertEquals(gatewayTargetH5.substringBefore('#'), h5Install.url)
            assertEquals("$ticketName=lms-gateway; Path=/; Secure; HttpOnly; SameSite=Strict", h5Install.line)

            val port443Install = session.lmsBrowserCookies(gatewayTarget443).single()
            assertEquals(gatewayTarget443, port443Install.url)

            // Gateway LMS session must reject direct LMS URLs.
            assertTrue(session.lmsBrowserCookies(lmsNewCourse).isEmpty())
            assertTrue(session.lmsBrowserCookies(lmsH5Homework).isEmpty())

            // Reject non-LMS, non-HTTPS, non-443, and non-canonical WebVPN targets.
            val nonCanonical = gatewayTargetNew.replace("/https/", "/HTTPS/")
            val missingSlash = gatewayTargetNew.substringBeforeLast("/course/")
            for (bad in listOf(
                vpn.toVpnUrl("https://jwxt.xjtu.edu.cn/"),
                vpn.toVpnUrl("http://lms-new.xjtu.edu.cn/course/12"),
                vpn.toVpnUrl("https://lms-new.xjtu.edu.cn:8443/course/12"),
                vpn.toVpnUrl("https://lms-new.xjtu.edu.cn.example.org/course/12"),
                WebVpnUrl.LOGIN_URL,
                nonCanonical,
                missingSlash,
            )) {
                assertTrue(session.lmsBrowserCookies(bad).isEmpty(), bad)
            }
            // Also confirm policy stays distinct from direct mode.
            assertTrue(policy.throughVpn)
        } finally {
            session.close()
        }
    }

    @Test
    fun lmsWebHandoffEnforcesSingleConsumptionExactUrlAndAccountSwitchGuard() = runTest {
        val install = checkNotNull(BrowserCookieInstall.forIssuer(casLogin, "TGC=synthetic"))
        var active = true
        var reads = 0
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        val single = BrowserSessionHandoff(lmsH5Homework, { active }) {
            reads++
            listOf(install)
        }
        assertEquals(listOf(install), single.consume(lmsH5Homework))
        assertTrue(single.consume(lmsH5Homework).isEmpty())
        assertEquals(1, reads)

        val wrong = BrowserSessionHandoff(lmsH5Homework, { active }) {
            reads++
            listOf(install)
        }
        assertTrue(wrong.consume(lmsNewCourse).isEmpty())
        assertTrue(wrong.consume(lmsH5Homework).isEmpty())
        assertEquals(1, reads)

        val switched = BrowserSessionHandoff(lmsNewCourse, { active }) {
            started.complete(Unit)
            release.await()
            listOf(install)
        }
        val inFlight = async { switched.consume(lmsNewCourse) }
        started.await()
        active = false
        release.complete(Unit)
        assertTrue(inFlight.await().isEmpty())
        assertFalse(switched.validFor(lmsNewCourse))
    }

    @Test
    fun appUserAgentMatchesHarmonyBridgeValidationContract() {
        val ua = com.xjtu.toolbox.network.APP_UA
        assertTrue(ua.isNotEmpty())
        assertTrue(ua.length <= 512)
        assertTrue(ua.none { it == '\r' || it == '\n' || it.code in 0..0x1f })
    }

    @Test
    fun directLmsWebExportsIdentity1DeepPathSsoCookiesWithoutLeakingSessionToH5() = runTest {
        val client = CasClient.create(engine = MockEngine { request ->
            val url = request.url
            when {
                url.toString().substringBefore('?') == LmsLogin.AUTH_URL -> {
                    val state = requireNotNull(url.parameters["state"])
                    respond(
                        "",
                        HttpStatusCode.Found,
                        headersOf(
                            HttpHeaders.Location to listOf("${LmsLogin.REDIRECT_URI}?code=synthetic&state=$state"),
                            HttpHeaders.SetCookie to listOf(
                                "SESSION=id1-root; Path=/; Secure; HttpOnly",
                                "KEYCLOAK_IDENTITY=kc-ticket; Path=/auth/realms/xjtu/; Secure; HttpOnly",
                            ),
                        ),
                    )
                }
                url.encodedPath == "/auth/callback" -> respond("callback")
                url == Url(LmsLogin.TOKEN_URL) -> respond("""{"access_token":"synthetic-token"}""")
                url == Url(LmsLogin.SESSION_URL) -> respond(
                    "",
                    headers = headersOf(LmsLogin.SESSION_HEADER, "synthetic-session"),
                )
                url == Url(lmsNewCourse) -> respond(
                    "course",
                    headers = headersOf(HttpHeaders.SetCookie, "session=lms-new-only; Path=/; Secure; HttpOnly"),
                )
                url == Url(lmsH5Homework) -> respond(
                    "homework",
                    headers = headersOf(HttpHeaders.SetCookie, "session=lms-h5-only; Path=/; Secure; HttpOnly"),
                )
                else -> error("Unexpected request: $url")
            }
        })
        val session = CampusSession(account(), MfaCoordinator(), client, gatewayCodec = vpn)
        try {
            session.loginSite(LoginType.LMS, interactive = false)
            client.exchange(CasRequest(lmsNewCourse), followRedirects = false)
            client.exchange(CasRequest(lmsH5Homework), followRedirects = false)

            val h5 = session.lmsBrowserCookies(lmsH5Homework).map { it.url to it.line }
            assertEquals(
                listOf(
                    "https://identity1.xjtu.edu.cn/" to "SESSION=id1-root; Path=/; Secure; HttpOnly; SameSite=Lax",
                    "https://identity1.xjtu.edu.cn/" to "KEYCLOAK_IDENTITY=kc-ticket; Path=/auth/realms/xjtu/; Secure; HttpOnly; SameSite=Lax",
                ),
                h5,
            )
            assertTrue(h5.none { (_, line) -> line.startsWith("session=") })
            assertTrue(h5.none { (url, _) -> url.contains("lms-new") || url.contains("lms-h5") })
        } finally {
            session.close()
        }
    }
}
