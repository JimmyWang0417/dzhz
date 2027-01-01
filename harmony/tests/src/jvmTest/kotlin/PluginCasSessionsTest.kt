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
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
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

// Isolated-client mock tests previously injected CampusSession(gatewayFactory = ...),
// which upstream/dev #1544 removed in favor of private CasClient.create() inside CampusSession.
// Origin policy, cookie validation, missing-codec, closed-session, and KtorAccounts epoch checks remain active here.
class PluginCasSessionsTest {
    private val vpn = CampusWebVpnCodec(::webVpnAesCfb128)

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
    fun missingCodecClosedSessionAndKtorAccountsCheckEpoch() = runTest {
        val alphaSite = site(id = "alpha-s", entryUrl = "https://alpha.xjtu.edu.cn/")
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
        assertTrue(noCodecSession.pluginCasSessions.isEmpty())
        assertNull(noCodecSession.pluginWebVpnClient)
        assertFailsWith<AccountSwitchedException> {
            noCodecSession.preparePluginWebSession("sample.alpha", 1, listOf(alphaSite), throughVpn = false, interactive = false)
        }
        assertFailsWith<AccountSwitchedException> {
            noCodecSession.pluginWebBrowserCookies("sample.alpha", 1, listOf(alphaSite), "https://alpha.xjtu.edu.cn/", false, setOf("alpha.xjtu.edu.cn"))
        }
        noCodecSession.unregisterPluginSites("sample.alpha")

        val accounts = KtorAccounts(
            store = AccountStore { SyntheticAccountVault() },
            clearBrowser = {},
            clearMemory = {},
            deleteData = {},
        )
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
