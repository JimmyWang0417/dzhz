package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.BrowserCookieInstall
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.SyntheticAccountVault
import com.xjtu.toolbox.plugin.PluginCasSite
import com.xjtu.toolbox.plugin.PluginManifest
import com.xjtu.toolbox.plugin.PluginRecord
import com.xjtu.toolbox.settings.SettingsStore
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
import kotlinx.io.IOException
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginCasSessionsTest {
    private val vpn = CampusWebVpnCodec(::webVpnAesCfb128)
    private val ticketName = "wengine_vpn_ticketwebvpn_xjtu_edu_cn"
    private val casLogin = "https://${XJTULogin.CAS_HOST}/cas/login"
    private val legacyCasLogin = "https://cas.xjtu.edu.cn/cas/login"

    private val publicKey by lazy {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        Base64.getEncoder().encodeToString(key.public.encoded)
    }

    private fun account(id: String = "fixture") = Account(
        accountId = id,
        password = "synthetic",
        fpVisitorId = "fixture",
        rsaPublicKey = publicKey,
        rsaKeyTime = System.currentTimeMillis(),
    )

    private fun site(
        id: String = "portal",
        entryUrl: String = "https://alpha.xjtu.edu.cn/",
        domains: List<String> = emptyList(),
        mustUseWebVpn: Boolean = false,
    ) = PluginCasSite(
        id = id,
        entryUrl = entryUrl,
        domains = domains,
        mustUseWebVpn = mustUseWebVpn,
    )

    private fun webRecord(
        id: String,
        versionCode: Int = 1,
        sites: List<PluginCasSite> = emptyList(),
        webCasSites: List<String> = sites.map { it.id },
        webVpn: String = "off",
    ) = PluginRecord(
        id = id,
        versionCode = versionCode,
        versionName = "$versionCode.0",
        manifest = PluginManifest(
            id = id,
            name = "Plugin $id",
            type = "web",
            versionCode = versionCode,
            webStartUrl = "https://alpha.xjtu.edu.cn/",
            webOrigins = listOf("https://alpha.xjtu.edu.cn"),
            webAllowSubdomains = true,
            webVpn = webVpn,
            casSites = sites,
            webCasSites = webCasSites,
        ),
    )

    @Test
    fun pluginCasSiteOriginsEnforcesDeclaredHostsGatewayAndOAuthGetOnly() {
        val origins = PluginCasSiteOrigins(
            site(
                entryUrl = "https://alpha.xjtu.edu.cn/",
                domains = listOf("api.xjtu.edu.cn", "xjtu.edu.cn"),
            ),
            vpn = null,
        )
        assertEquals("alpha.xjtu.edu.cn", origins.entryHost)
        assertTrue(origins.logical(Url("https://alpha.xjtu.edu.cn/home")) != null)
        assertTrue(origins.logical(Url("https://sub.alpha.xjtu.edu.cn/page")) != null)
        assertTrue(origins.logical(Url("https://api.xjtu.edu.cn/v1")) != null)
        assertTrue(origins.logical(Url("https://v2.api.xjtu.edu.cn/v2")) != null)
        assertTrue(origins.canPost(Url("https://alpha.xjtu.edu.cn/submit")))
        assertTrue(origins.canPost(Url("https://sub.api.xjtu.edu.cn/save")))

        // WebVPN and legacy CAS hosts are never matched directly as site hosts even with xjtu.edu.cn declared.
        assertFalse(origins.logical(Url("https://webvpn.xjtu.edu.cn/")) != null)
        assertFalse(origins.logical(Url("https://webvpn.xjtu.edu.cn/https/abc/")) != null)
        assertFalse(origins.logical(Url("https://cas.xjtu.edu.cn/login")) != null)

        // CampusOAuth.HOST is allowed only for GET authorization endpoints.
        assertTrue(origins.logical(Url("${CampusOAuth.URL}?client_id=1")) != null)
        assertTrue(origins.logical(Url("${CampusOAuth.SW_URL}?client_id=1")) != null)
        assertFalse(origins.logical(Url("https://${CampusOAuth.HOST}/other")) != null)
        assertFalse(origins.canPost(Url(CampusOAuth.URL)))
        assertFalse(origins.canPost(Url(CampusOAuth.SW_URL)))

        // Narrow origins reject undeclared sibling hosts.
        val narrow = PluginCasSiteOrigins(site(entryUrl = "https://alpha.xjtu.edu.cn/"), vpn = null)
        assertFalse(narrow.logical(Url("https://beta.xjtu.edu.cn/")) != null)
        assertFalse(narrow.logical(Url("https://evilalpha.xjtu.edu.cn/")) != null)
        assertFalse(narrow.logical(Url("https://evil.example.org/")) != null)
        assertFalse(narrow.logical(Url("http://alpha.xjtu.edu.cn/")) != null)

        // Gateway-backed origins map site URLs through WebVPN while keeping login root accessible.
        val proxied = PluginCasSiteOrigins(site(entryUrl = "https://alpha.xjtu.edu.cn/"), vpn = vpn)
        val wireUrl = assertNotNull(proxied.wire(Url("https://alpha.xjtu.edu.cn/info")))
        assertEquals(WebVpnUrl.INSTITUTION, wireUrl.host)
        assertEquals("https://alpha.xjtu.edu.cn/info", proxied.logical(wireUrl)?.toString())
        assertEquals(Url(WebVpnUrl.LOGIN_URL), proxied.logical(Url(WebVpnUrl.LOGIN_URL)))

        // Invalid entryUrl values are rejected immediately.
        for (bad in listOf(
            "https://alpha.xjtu.edu.cn/login",
            "https://alpha.xjtu.edu.cn/app/index",
            "http://alpha.xjtu.edu.cn/",
            "https://alpha.xjtu.edu.cn:8443/",
            "https://user@alpha.xjtu.edu.cn/",
            "https://evil.example.org/",
            "https://webvpn.xjtu.edu.cn/",
            "https://login.xjtu.edu.cn/",
            "https://cas.xjtu.edu.cn/",
        )) {
            assertFailsWith<IllegalArgumentException>("Expected failure for $bad") {
                PluginCasSiteOrigins(site(entryUrl = bad), vpn = null)
            }
        }
    }

    @Test
    fun forPluginSiteValidatesDomainsCasExclusionsAndCookieAttributes() {
        val allowed = setOf("alpha.xjtu.edu.cn")
        assertNotNull(
            BrowserCookieInstall.forPluginSite(
                "https://alpha.xjtu.edu.cn/",
                "sid=abc; Path=/; Secure; HttpOnly; SameSite=Lax",
                allowed,
            ),
        )
        assertNotNull(
            BrowserCookieInstall.forPluginSite(
                "https://sub.alpha.xjtu.edu.cn/",
                "sub_sid=xyz; Domain=.alpha.xjtu.edu.cn; Path=/; Secure; SameSite=None",
                allowed,
            ),
        )
        assertNull(
            BrowserCookieInstall.forPluginSite(
                "https://sub.alpha.xjtu.edu.cn/",
                "sub_sid=xyz; Path=/; SameSite=Lax",
                allowed,
                allowSubdomains = false,
            ),
        )
        assertNotNull(
            BrowserCookieInstall.forPluginSite(
                "https://alpha.xjtu.edu.cn/",
                "keep=1; Path=/; Max-Age=3600; HttpOnly",
                allowed,
            ),
        )
        assertNotNull(
            BrowserCookieInstall.forPluginSite(
                "https://alpha.xjtu.edu.cn/",
                "exp=1; Path=/; Expires=Wed, 01 Jan 2098 00:00:00 GMT; Secure",
                allowed,
            ),
        )

        val wideAllowed = setOf("xjtu.edu.cn", "alpha.xjtu.edu.cn")
        for ((url, line) in listOf(
            "https://login.xjtu.edu.cn/" to "TGC=cas-tgc; Path=/cas; Secure; HttpOnly",
            "https://login.xjtu.edu.cn/" to "SESSION=cas-sid; Path=/cas; Secure; HttpOnly",
            "https://cas.xjtu.edu.cn/" to "TGC=legacy-tgc; Path=/cas; Secure; HttpOnly",
            "https://alpha.xjtu.edu.cn/" to "TGC=leaked-tgc; Path=/; Secure; HttpOnly",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Domain=login.xjtu.edu.cn; Path=/",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Domain=cas.xjtu.edu.cn; Path=/",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Domain=xjtu.edu.cn; Path=/",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Domain=beta.xjtu.edu.cn; Path=/",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Domain=evil.example.org; Path=/",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Domain=localhost; Path=/",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Domain=alpha.xjtu.edu.cn.; Path=/",
            "https://beta.xjtu.edu.cn/" to "sid=1; Path=/; SameSite=Lax",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Path=/; SameSite=None",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Path=/; Max-Age=0",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Path=/; Max-Age=-5",
            "https://alpha.xjtu.edu.cn/" to "sid=1; Path=/; Partitioned",
            "http://alpha.xjtu.edu.cn/" to "sid=1; Path=/",
            "https://alpha.xjtu.edu.cn:8443/" to "sid=1; Path=/",
            "https://user@alpha.xjtu.edu.cn/" to "sid=1; Path=/",
            "https://alpha.xjtu.edu.cn/" to "sid=1\r\nInjected=1; Path=/",
        )) {
            val scope = if ("login.xjtu" in url || "cas.xjtu" in url) wideAllowed else allowed
            assertNull(BrowserCookieInstall.forPluginSite(url, line, scope), "Should reject $url -> $line")
        }
    }

    @Test
    fun directPrepareAndCookieExportIsolateCasTgcPluginsAndVersions() = runTest {
        val alphaSite = site(
            id = "alpha-s", entryUrl = "https://alpha.xjtu.edu.cn/",
            domains = listOf("sub.alpha.xjtu.edu.cn"),
        )
        val brokenSite = site(id = "broken-s", entryUrl = "https://broken.xjtu.edu.cn/")
        val betaSite = site(id = "beta-s", entryUrl = "https://beta.xjtu.edu.cn/")
        val ordinary = CasClient.create(engine = MockEngine { error("Ordinary client must not be used") })
        val session = CampusSession(
            account = account(),
            mfa = MfaCoordinator(),
            client = ordinary,
            gatewayCodec = vpn,
            networkMode = { SettingsStore.NETWORK_DIRECT },
            gatewayFactory = { origins ->
                CasClient.create(
                    isolatedOrigins = origins,
                    engine = MockEngine { request ->
                        when (request.url.host) {
                            "alpha.xjtu.edu.cn" -> respond(
                                "alpha-ok",
                                headers = headersOf(
                                    HttpHeaders.SetCookie to listOf(
                                        "ALPHA_SID=alpha-v1; Path=/; Secure; HttpOnly",
                                        "TGC=never-export; Path=/; Secure; HttpOnly",
                                    ),
                                ),
                            )
                            "sub.alpha.xjtu.edu.cn" -> respond(
                                "sub-ok",
                                headers = headersOf(
                                    HttpHeaders.SetCookie,
                                    "SUB_SID=alpha-sub; Path=/; Secure; HttpOnly",
                                ),
                            )
                            "beta.xjtu.edu.cn" -> respond(
                                "beta-ok",
                                headers = headersOf(
                                    HttpHeaders.SetCookie,
                                    "BETA_SID=beta-v1; Path=/; Secure; HttpOnly",
                                ),
                            )
                            XJTULogin.CAS_HOST -> respond(
                                "",
                                headers = headersOf(
                                    HttpHeaders.SetCookie to listOf(
                                        "TGC=cas-tgc; Path=/cas; Secure; HttpOnly",
                                        "SESSION=cas-secret; Path=/cas; Secure; HttpOnly",
                                    ),
                                ),
                            )
                            "cas.xjtu.edu.cn" -> respond(
                                "",
                                headers = headersOf(HttpHeaders.SetCookie, "TGC=legacy-tgc; Path=/cas; Secure; HttpOnly"),
                            )
                            "broken.xjtu.edu.cn" -> respond("down", HttpStatusCode.InternalServerError)
                            else -> error("Unexpected host: ${request.url}")
                        }
                    },
                )
            },
        )
        try {
            // Broken second site must not fail preparePluginWebSession.
            session.preparePluginWebSession(
                pluginId = "sample.alpha",
                versionCode = 1,
                sites = listOf(alphaSite, brokenSite),
                throughVpn = false,
                interactive = false,
            )
            session.preparePluginWebSession(
                pluginId = "sample.beta",
                versionCode = 1,
                sites = listOf(betaSite),
                throughVpn = false,
                interactive = false,
            )
            val alphaBinding = assertNotNull(session.pluginCasSessions[pluginSiteKey("sample.alpha", "alpha-s")])
            assertFailsWith<CasOriginRejected> {
                alphaBinding.client.exchange(CasRequest("https://unlisted.alpha.xjtu.edu.cn/"), followRedirects = false)
            }
            alphaBinding.client.exchange(CasRequest("https://sub.alpha.xjtu.edu.cn/"), followRedirects = false)
            alphaBinding.client.exchange(CasRequest(casLogin), followRedirects = false)
            assertFailsWith<CasOriginRejected> {
                alphaBinding.client.exchange(CasRequest(legacyCasLogin), followRedirects = false)
            }

            val alphaCookies = session.pluginWebBrowserCookies(
                pluginId = "sample.alpha",
                versionCode = 1,
                sites = listOf(alphaSite),
                destination = "https://alpha.xjtu.edu.cn/",
                throughVpn = false,
                allowedHosts = setOf("alpha.xjtu.edu.cn"),
            )
            assertEquals(
                listOf(
                    "https://alpha.xjtu.edu.cn/" to "ALPHA_SID=alpha-v1; Path=/; Secure; HttpOnly; SameSite=Lax",
                    "https://sub.alpha.xjtu.edu.cn/" to "SUB_SID=alpha-sub; Path=/; Secure; HttpOnly; SameSite=Lax",
                ),
                alphaCookies.map { it.url to it.line },
            )
            assertTrue(alphaCookies.none { "TGC=" in it.line || "cas-secret" in it.line || "BETA_SID" in it.line })

            // Direct pluginSiteCookies rejects CAS hosts and TGC even if xjtu.edu.cn is passed.
            val rawCookies = alphaBinding.client.pluginSiteCookies(setOf("xjtu.edu.cn", "login.xjtu.edu.cn", "cas.xjtu.edu.cn"))
            assertTrue(rawCookies.none { it.first.contains("login.xjtu.edu.cn") || it.first.contains("cas.xjtu.edu.cn") })
            assertTrue(rawCookies.none { it.second.startsWith("TGC=") || "cas-secret" in it.second })

            // Wrong versionCode returns no cookies.
            assertTrue(
                session.pluginWebBrowserCookies(
                    pluginId = "sample.alpha",
                    versionCode = 2,
                    sites = listOf(alphaSite),
                    destination = "https://alpha.xjtu.edu.cn/",
                    throughVpn = false,
                    allowedHosts = setOf("alpha.xjtu.edu.cn"),
                ).isEmpty(),
            )

            // Unregister removes only sample.alpha and keeps sample.beta intact.
            session.unregisterPluginSites("sample.alpha")
            assertNull(session.pluginCasSessions[pluginSiteKey("sample.alpha", "alpha-s")])
            assertNull(session.pluginCasSessions[pluginSiteKey("sample.alpha", "broken-s")])
            assertNotNull(session.pluginCasSessions[pluginSiteKey("sample.beta", "beta-s")])
            val betaCookies = session.pluginWebBrowserCookies(
                pluginId = "sample.beta",
                versionCode = 1,
                sites = listOf(betaSite),
                destination = "https://beta.xjtu.edu.cn/",
                throughVpn = false,
                allowedHosts = setOf("beta.xjtu.edu.cn"),
            )
            assertEquals(1, betaCookies.size)
            assertTrue(betaCookies.single().line.startsWith("BETA_SID=beta-v1;"))
        } finally {
            session.close()
        }
    }

    @Test
    fun webVpnFlowWorksWithoutWebCasSitesDeduplicatesAndPropagatesFailures() = runTest {
        val alphaSite = site(id = "alpha-s", entryUrl = "https://alpha.xjtu.edu.cn/", mustUseWebVpn = true)
        val vpnDestination = vpn.toVpnUrl("https://alpha.xjtu.edu.cn/home")
        val ordinary = CasClient.create(engine = MockEngine { error("Ordinary client must not be used") })
        val session = CampusSession(
            account = account(),
            mfa = MfaCoordinator(),
            client = ordinary,
            gatewayCodec = vpn,
            gatewayFactory = { origins ->
                check(origins.throughVpn)
                CasClient.create(
                    isolatedOrigins = origins,
                    engine = MockEngine { request ->
                        val raw = vpn.fromVpnUrl(request.url.toString()) ?: request.url.toString()
                        when {
                            request.url == Url(WebVpnUrl.LOGIN_URL) -> respond(
                                "gateway-ok",
                                headers = headersOf(
                                    HttpHeaders.SetCookie to listOf(
                                        "$ticketName=shared-vpn-ticket; Path=/; Secure; HttpOnly",
                                        "TGC=not-vpn-ticket; Path=/; Secure; HttpOnly",
                                    ),
                                ),
                            )
                            raw == "https://alpha.xjtu.edu.cn/" -> respond("site-ok")
                            else -> error("Unexpected VPN request: $raw")
                        }
                    },
                )
            },
        )
        try {
            // Works even when webCasSites is empty.
            session.preparePluginWebSession(
                pluginId = "sample.vpn",
                versionCode = 1,
                sites = emptyList(),
                throughVpn = true,
                interactive = false,
            )
            assertNotNull(session.pluginWebVpnClient)
            assertTrue(session.pluginWebVpnClient!!.isolatedOrigins is PluginWebVpnOrigins)

            // Also bind a VPN-backed site; ticket cookies must deduplicate across both clients.
            session.preparePluginWebSession(
                pluginId = "sample.vpn",
                versionCode = 1,
                sites = listOf(alphaSite),
                throughVpn = true,
                interactive = false,
            )
            val installs = session.pluginWebBrowserCookies(
                pluginId = "sample.vpn",
                versionCode = 1,
                sites = listOf(alphaSite),
                destination = "$vpnDestination#section",
                throughVpn = true,
                allowedHosts = setOf("alpha.xjtu.edu.cn"),
            )
            assertEquals(1, installs.size)
            assertEquals(vpnDestination, installs.single().url)
            assertEquals("$ticketName=shared-vpn-ticket; Path=/; Secure; HttpOnly; SameSite=Strict", installs.single().line)

            // WebVPN mode rejects direct destinations.
            assertTrue(
                session.pluginWebBrowserCookies(
                    pluginId = "sample.vpn",
                    versionCode = 1,
                    sites = listOf(alphaSite),
                    destination = "https://alpha.xjtu.edu.cn/home",
                    throughVpn = true,
                    allowedHosts = setOf("alpha.xjtu.edu.cn"),
                ).isEmpty(),
            )
        } finally {
            session.close()
        }

        // Propagates failure when gatewayCodec is missing.
        val noCodecSession = CampusSession(
            account = account(),
            mfa = MfaCoordinator(),
            client = CasClient.create(engine = MockEngine { respond("") }),
            gatewayCodec = null,
        )
        try {
            assertFailsWith<IOException> {
                noCodecSession.preparePluginWebSession(
                    pluginId = "sample.vpn",
                    versionCode = 1,
                    sites = emptyList(),
                    throughVpn = true,
                    interactive = false,
                )
            }
        } finally {
            noCodecSession.close()
        }

        // Propagates failure when gateway login cannot complete.
        val failingSession = CampusSession(
            account = account(),
            mfa = MfaCoordinator(),
            client = CasClient.create(engine = MockEngine { respond("") }),
            gatewayCodec = vpn,
            gatewayFactory = { origins ->
                CasClient.create(
                    isolatedOrigins = origins,
                    engine = MockEngine { request ->
                        when (request.url) {
                            Url(WebVpnUrl.LOGIN_URL) -> respond(
                                "",
                                HttpStatusCode.Found,
                                headersOf(HttpHeaders.Location, casLogin),
                            )
                            Url(casLogin) -> respond("error", HttpStatusCode.InternalServerError)
                            else -> error("Unexpected failing VPN request: ${request.url}")
                        }
                    },
                )
            },
        )
        try {
            assertFailsWith<Exception> {
                failingSession.preparePluginWebSession(
                    pluginId = "sample.vpn",
                    versionCode = 1,
                    sites = emptyList(),
                    throughVpn = true,
                    interactive = false,
                )
            }
        } finally {
            failingSession.close()
        }
    }

    @Test
    fun closeInvalidatesSessionsUnregisterNeverBlocksOnSlowAuthAndKtorAccountsChecksEpoch() = runTest {
        val alphaSite = site(id = "alpha-s", entryUrl = "https://alpha.xjtu.edu.cn/")
        val betaSite = site(id = "beta-s", entryUrl = "https://beta.xjtu.edu.cn/")
        val alphaStarted = CompletableDeferred<Unit>()
        val releaseAlpha = CompletableDeferred<Unit>()

        val session = CampusSession(
            account = account(),
            mfa = MfaCoordinator(),
            client = CasClient.create(engine = MockEngine { respond("") }),
            gatewayCodec = vpn,
            gatewayFactory = { origins ->
                CasClient.create(
                    isolatedOrigins = origins,
                    engine = MockEngine { request ->
                        when (request.url.host) {
                            "alpha.xjtu.edu.cn" -> {
                                alphaStarted.complete(Unit)
                                releaseAlpha.await()
                                respond("alpha-late", headers = headersOf(HttpHeaders.SetCookie, "ALPHA=1; Path=/; Secure"))
                            }
                            "beta.xjtu.edu.cn" -> respond(
                                "beta-ok",
                                headers = headersOf(HttpHeaders.SetCookie, "BETA=1; Path=/; Secure"),
                            )
                            else -> error("Unexpected host: ${request.url}")
                        }
                    },
                )
            },
        )
        try {
            session.preparePluginWebSession("sample.beta", 1, listOf(betaSite), throughVpn = false, interactive = false)
            val pending = async {
                session.preparePluginWebSession("sample.alpha", 1, listOf(alphaSite), throughVpn = false, interactive = false)
            }
            alphaStarted.await()

            // Must complete without waiting on releaseAlpha (pluginCasLock is never held during network I/O).
            session.unregisterPluginSites("sample.beta")
            assertNull(session.pluginCasSessions[pluginSiteKey("sample.beta", "beta-s")])
            releaseAlpha.complete(Unit)
            pending.await()
        } finally {
            session.close()
        }
        assertTrue(session.pluginCasSessions.isEmpty())
        assertNull(session.pluginWebVpnClient)
        assertFailsWith<CancellationException> {
            session.preparePluginWebSession("sample.alpha", 1, listOf(alphaSite), throughVpn = false, interactive = false)
        }
        assertFailsWith<CancellationException> {
            session.pluginWebBrowserCookies("sample.alpha", 1, listOf(alphaSite), "https://alpha.xjtu.edu.cn/", false, setOf("alpha.xjtu.edu.cn"))
        }
        // Safe even after close().
        session.unregisterPluginSites("sample.alpha")

        val accounts = KtorAccounts(
            store = AccountStore { SyntheticAccountVault() },
            clearBrowser = {},
            clearMemory = {},
            deleteData = {},
        )
        // Safe when no session is active.
        accounts.unregisterPluginSites("sample.alpha")
        val record = webRecord("sample.alpha", sites = listOf(alphaSite))
        val staleEpoch = AccountContext.switchEpoch - 1
        assertFailsWith<AccountSwitchedException> {
            accounts.preparePluginWebSession(staleEpoch, "fixture", record, throughVpn = false)
        }
        assertFailsWith<AccountSwitchedException> {
            accounts.pluginWebBrowserCookies(staleEpoch, "fixture", record, "https://alpha.xjtu.edu.cn/", false, setOf("alpha.xjtu.edu.cn"))
        }
    }
}
