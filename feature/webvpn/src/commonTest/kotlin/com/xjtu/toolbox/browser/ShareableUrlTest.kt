package com.xjtu.toolbox.browser

import com.xjtu.toolbox.network.APP_UA
import com.xjtu.toolbox.webvpn.WebVpnCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 「对外用的地址」那条规则的判据（`:core` 的 [shareableUrl]）。 */
class ShareableUrlTest {

    private val gateway = "https://webvpn.xjtu.edu.cn/https/77726e6f746963652e6578616d706c65/" +
        "d3JkdnBuaXN0aGViZXN0/notice"

    /** 只会把 [originals] 里认得的那一个换回去，别的都算「解不出来」。 */
    private class FixtureCodec(private val originals: Map<String, String?>) : WebVpnCodec {
        override fun toVpnUrl(url: String): String = url
        override fun fromVpnUrl(vpnUrl: String): String? = originals[vpnUrl]
    }

    @Test
    fun `网关地址换回原始地址`() {
        val codec = FixtureCodec(mapOf(gateway to "https://notice.example.invalid/notice"))
        assertEquals("https://notice.example.invalid/notice", shareableUrl(gateway, codec))
    }

    @Test
    fun `解不出原地址时原样还回去，不交空串出去`() {
        // codec 认得这条网关地址，但给出的原地址是空串 —— 交出去等于「复制了一个空链接」
        val codec = FixtureCodec(mapOf(gateway to "   "))
        assertEquals(gateway, shareableUrl(gateway, codec))
    }

    @Test
    fun `不改用户那个字符串本身（前后空格与大小写都不动）`() {
        val codec = FixtureCodec(emptyMap())
        val raw = " HTTPS://Notice.Example.Invalid/A "
        assertEquals(raw, shareableUrl(raw, codec))
    }

    @Test fun toolbarUsesOriginalHostWithoutExposingQuery() {
        val codec = FixtureCodec(mapOf(gateway to "https://www.example.invalid/notice?id=42"))
        assertEquals("example.invalid", browserDisplayHost(gateway, codec))
        assertEquals("", browserDisplayHost("about:blank", codec))
    }

    @Test fun bothViewsUseMobileRenderingPreferences() {
        val url = "https://DZPZ.xjtu.edu.cn/form"
        assertEquals(true, BrowserPreferences.desktopByDefault(url))
        assertEquals(false, BrowserPreferences.desktopByDefault("https://example.invalid/?to=$url"))
        assertEquals(null, BrowserPreferences.darkChoice(url, false, true))
        assertEquals(false, BrowserPreferences.darkChoice(url, true, false))
        assertEquals(true, BrowserPreferences.darkChoice(url, true, true))
        assertEquals(null, BrowserPreferences.darkChoice("https://cas.xjtu.edu.cn/", true, true))
    }

    @Test fun certificateLayoutFollowsTheOriginalSiteAcrossGatewayRouting() {
        val form = "https://dzpz.xjtu.edu.cn/wui/index.html#/apply"
        val codec = object : WebVpnCodec {
            override fun toVpnUrl(url: String) = if (url == form) gateway else url
            override fun fromVpnUrl(vpnUrl: String) = form.takeIf { vpnUrl == gateway }
        }
        val destination = BrowserDestination(form, "")
        val proxied = destination.resolve(true, codec).url
        assertEquals(gateway, proxied)
        assertEquals(true, BrowserPreferences.desktopByDefault(proxied, codec))
        assertEquals(true, BrowserPreferences.desktopByDefault(destination.resolve(false, codec).url, codec))
        assertEquals(false, BrowserPreferences.desktopByDefault(proxied, FixtureCodec(emptyMap())))
        for (other in listOf("https://webvpn.xjtu.edu.cn/login", "https://notdzpz.xjtu.edu.cn/",
            "https://example.org/?next=$form")) {
            assertEquals(false, BrowserPreferences.desktopByDefault(other, codec))
            assertEquals(false, BrowserPreferences.desktopByDefault(gateway, FixtureCodec(mapOf(gateway to other))))
        }
    }

    @Test fun certificateLoginKeepsTheInitialLayoutWithoutEnablingDesktopOnAuthPages() {
        val login = "https://dzpz.xjtu.edu.cn/wui/cas-entrance.jsp?path=%2Fworkflow"
        val codec = FixtureCodec(mapOf(gateway to login))
        val mode = BrowserDesktopMode(codec)
        for (url in listOf(login, gateway)) {
            assertTrue(BrowserPreferences.desktopByDefault(url, codec))
            assertTrue(isBrowserAuthHop(shareableUrl(url, codec)))
            assertNull(mode.choice(url))
            assertFalse(mode.toggle(url))
            assertEquals(APP_UA, mode.userAgent(url))
        }
        assertEquals(true, mode.choice("https://dzpz.xjtu.edu.cn/workflow"))
    }

    @Test fun onlyRegularJwxtPagesSwitchUserAgent() {
        val jwxt = "https://JWXT.xjtu.edu.cn/jwapp/sys/homeapp/home/index.html"
        val mode = BrowserDesktopMode(FixtureCodec(mapOf(gateway to jwxt)))
        for (url in listOf(jwxt, gateway)) {
            assertEquals(true, mode.choice(url))
            assertTrue("Windows NT" in mode.userAgent(url))
            assertFalse("Mobile" in mode.userAgent(url))
        }
        val form = "https://dzpz.xjtu.edu.cn/form"
        assertEquals(true, mode.choice(form))
        assertEquals(APP_UA, mode.userAgent(form))
        for (url in listOf(
            "https://notjwxt.xjtu.edu.cn/", "https://jwxt.xjtu.edu.cn.invalid/",
            "https://jwxt.xjtu.edu.cn@outside.org/", "https://example.org/?next=$jwxt",
            "https://jwapp.xjtu.edu.cn/", "https://webvpn.xjtu.edu.cn/login",
            "https://login.xjtu.edu.cn/cas/login?service=$jwxt", "https://jwxt.xjtu.edu.cn/cas/login",
            "$jwxt?ticket=sample", "$jwxt?code=sample&state=example",
        )) {
            assertFalse(mode.choice(url) == true, url)
            assertEquals(APP_UA, mode.userAgent(url), url)
            val proxied = BrowserDesktopMode(FixtureCodec(mapOf(gateway to url)))
            assertFalse(proxied.choice(gateway) == true, url)
            assertEquals(APP_UA, proxied.userAgent(gateway), url)
        }
    }

    @Test fun encodedCallbackNamesKeepTheLoginUaAndHideTheToggle() {
        for (query in listOf("%74icket=sample", "%63ode=one&%73tate=two")) {
            val callback = "https://jwxt.xjtu.edu.cn/home?$query"
            val mode = BrowserDesktopMode(FixtureCodec(mapOf(gateway to callback)))
            for (url in listOf(callback, gateway)) {
                assertNull(mode.choice(url))
                assertFalse(mode.toggle(url))
                assertEquals(APP_UA, mode.userAgent(url))
            }
        }
    }

    @Test fun desktopChoiceSurvivesLoginAndGatewayChangesWithinOneVisit() {
        val jwxt = "https://jwxt.xjtu.edu.cn/home"
        val codec = FixtureCodec(mapOf(gateway to jwxt))
        val mode = BrowserDesktopMode(codec)
        val desktop = mode.userAgent(jwxt)
        mode.toggle(jwxt)
        assertEquals(false, mode.choice(gateway))
        assertEquals(APP_UA, mode.userAgent(gateway))
        assertEquals(APP_UA, mode.userAgent("https://login.xjtu.edu.cn/cas/login"))
        assertEquals(APP_UA, mode.userAgent("$jwxt/next"))
        assertEquals(desktop, BrowserDesktopMode(codec).userAgent(jwxt))
        mode.toggle(gateway)
        assertEquals(true, mode.choice(jwxt))
        assertEquals(desktop, mode.userAgent(jwxt))
        assertNull(mode.choice("$jwxt?ticket=sample"))
        assertFalse(mode.toggle("$jwxt?ticket=sample"))
        assertEquals(desktop, mode.userAgent(jwxt))
        assertEquals(APP_UA, mode.userAgent("$jwxt?ticket=sample"))
        val other = "https://example.org/"
        mode.toggle(other)
        assertEquals(true, mode.choice(other))
        assertEquals(APP_UA, mode.userAgent(other))
    }

    @Test fun sportsLaunchFieldsAreRemovedAfterGatewayResolution() {
        val base = "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/"
        val page = base + "?uid=a&term_id=42&student_num=b&card_id=c&timestamp=1&nonce=d&login_type=4&" +
            "school_id=e&user_type=2&%75id=f&UID=g&term_id=43&label=a%26b#/pages/index/index?uid=h&student_num=i"
        val codec = FixtureCodec(mapOf(gateway to page))
        val expected = base + "?term_id=42&term_id=43&label=a%26b#/pages/index/index"
        for (source in listOf(page, gateway)) {
            assertEquals(expected, browserActionUrl(source, codec))
            assertEquals(expected, browserPublicActionUrl(source, codec))
        }
        assertEquals(page, shareableUrl(gateway, codec))
        val module = "https://tyxylp.xjtu.edu.cn/v3/index.php/test"
        assertEquals(module, browserPublicActionUrl("$module?card_id=1&nonce=2", codec))
        assertEquals(module, browserActionUrl("$module#uid=3&school_id=4", codec))
    }

    @Test fun cleaningDoesNotTurnRestrictedLinksIntoPublicOnes() {
        val base = "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/"
        for (suffix in listOf("?token=fixture", "?sign=fixture", "#/pages/run?token=fixture")) {
            val raw = base + suffix
            val codec = FixtureCodec(mapOf(gateway to raw))
            assertNull(browserPublicActionUrl(gateway, codec))
            assertNull(browserPublicActionUrl(raw, codec))
            assertEquals(base + suffix.substringBefore('?'), browserActionUrl(gateway, codec))
        }
        val direct = FixtureCodec(emptyMap())
        assertNull(browserPublicActionUrl(base.replace("https:", "http:") + "?uid=1", direct))
        for (url in listOf(base.replace("edu.cn/", "edu.cn.example.org/"), "https://tyxylp.xjtu.edu.cn/news")) {
            val raw = "$url?uid=1#/route?item=2"
            assertEquals(raw, browserActionUrl(raw, direct))
            assertEquals(raw, browserPublicActionUrl(raw, direct))
        }
    }

    @Test fun distinguishesTheCampusRootFromStrictSubdomains() {
        val root = BrowserPreferences.CAMPUS_DOMAIN
        assertEquals(true, BrowserPreferences.isCampusHost(root))
        assertEquals(false, BrowserPreferences.isCampusHost(root, includeRoot = false))
        assertEquals(true, BrowserPreferences.isCampusHost("dept.$root", includeRoot = false))
        assertEquals(false, BrowserPreferences.isCampusHost("fake$root"))
        assertEquals(false, BrowserPreferences.isCampusHost("$root.example"))
    }
}
