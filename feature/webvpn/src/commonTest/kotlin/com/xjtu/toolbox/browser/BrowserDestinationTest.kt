package com.xjtu.toolbox.browser

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.webvpn.WebVpnCodec
import kotlin.test.*

class BrowserDestinationTest {
    @BeforeTest
    fun setUp() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
    }

    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }
    private val encoded = mutableListOf<String>()
    private val vpn = object : WebVpnCodec {
        override fun toVpnUrl(url: String): String {
            encoded.add(url)
            return "https://webvpn.xjtu.edu.cn/encoded/${encoded.size}"
        }
        override fun fromVpnUrl(vpnUrl: String): String? = null
    }

    @Test fun downloadOriginAcceptsOnlyTheOriginalHttpsAuthority() {
        val origin = "https://proof.example"
        for (value in listOf(origin, "$origin/path", "$origin?x", "https://PROOF.example:443/a")) {
            assertTrue(BrowserPreferences.matchesDownloadOrigin(value, origin))
        }
        for (value in listOf("http://proof.example/", "$origin:8443/", "$origin@other.example/",
            "https://user@proof.example/", "$origin.evil/", "$origin\\@evil/", "$origin:443@evil/", "$origin /")) {
            assertFalse(BrowserPreferences.matchesDownloadOrigin(value, origin))
        }
    }

    @Test fun miniProgramHintMatchesOnlyTheActualHost() {
        for (link in listOf("https://servicewechat.com/", "https://A.ServiceWechat.com/page")) {
            assertEquals("小程序链接请用外部浏览器打开", BrowserPreferences.pageHint(browserHost(link)))
        }
        for (link in listOf("https://notservicewechat.com/", "https://servicewechat.com.example/",
            "https://ss.xjtu.edu.cn/?to=servicewechat.com", "about:blank")) {
            assertNull(BrowserPreferences.pageHint(browserHost(link)))
        }
    }

    @Test fun gatewaySignInIsOnlyAvailableToOrdinarySchoolPages() {
        val entry = "https://webvpn.xjtu.edu.cn:443/https/fixture"
        assertTrue(BrowserPreferences.allowsGatewayLogin(entry, restricted = false))
        assertFalse(BrowserPreferences.allowsGatewayLogin(entry, restricted = true))
        for (page in listOf("https://webvpn.xjtu.edu.cn.example.org/", "https://xjtu-links.com/",
            "http://webvpn.xjtu.edu.cn/", "https://a@webvpn.xjtu.edu.cn/", "https://xjtu.edu.cn:444/")) {
            assertFalse(BrowserPreferences.allowsGatewayLogin(page, restricted = false))
        }
    }

    @Test fun destinationSelectsOneBackendForBothUrls() {
        val start = "https://login.xjtu.edu.cn/cas/login?service=test"
        val end = "http://rg.lib.xjtu.edu.cn:8086/seat?a=1#map"
        val page = BrowserDestination(start, end)
        assertEquals(LoginType.LIBRARY, page.site)
        val direct = page.resolve(false, vpn)
        assertEquals(start, direct.url)
        assertEquals(end, direct.then)
        assertTrue(encoded.isEmpty())
        val proxy = page.resolve(true, vpn)
        assertEquals(listOf(start, end), encoded)
        assertTrue(proxy.url.endsWith("/1"))
        assertTrue(proxy.then.endsWith("/2"))
        assertFalse(page.toString().contains("service=test"))
    }

    @Test fun siteNamesMatchWholeHostsOnly() {
        for ((host, type) in mapOf(
            "ss" to LoginType.SS, "qms" to LoginType.QMS,
            "LMS-H5" to LoginType.LMS, "lms-new" to LoginType.LMS,
            "tyxylp" to LoginType.FITNESS, "jwapp" to LoginType.JWAPP,
            "ncard" to LoginType.CAMPUS_CARD, "dzpz" to LoginType.DZPZ,
            "bk-kq" to LoginType.ATTENDANCE, "yjs-kq" to LoginType.ATTENDANCE,
            "iclassface" to LoginType.ICLASSFACE,
            "kq" to LoginType.ATTENDANCE, "ywtb" to LoginType.YWTB,
            "workflow" to LoginType.YWTB, "rg.lib" to LoginType.LIBRARY,
        )) {
            val url = "https://$host.xjtu.edu.cn"
            assertEquals(type, BrowserDestination(url, "").site)
            assertEquals(LoginType.JWXT, BrowserDestination("$url.example.org/", "").site)
        }
        assertEquals(LoginType.VENUE, BrowserDestination("http://202.117.17.144/web/", "").site)
    }

    @Test fun externalAndAlreadyWrappedUrlsPassThrough() {
        for (url in listOf("", "about:blank", "https://xjtu.edu.cn/", "https://example.org/",
            "https://webvpn.xjtu.edu.cn:443/login", "https://webvpn.xjtu.edu.cn/https/test",
            "https://rg.lib.xjtu.edu.cn.example.org/", "https://a@rg.lib.xjtu.edu.cn/")) {
            assertEquals(url, BrowserDestination(url, "").resolve(true, vpn).url)
        }
        assertTrue(encoded.isEmpty())
    }
}
