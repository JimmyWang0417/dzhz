package com.xjtu.toolbox.browser

import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `:shared:network` 中学校链接与剪贴板 URL 规则的跨平台单测（基于 Ktor `Url`）。 */
class SchoolLinksRulesTest {

    @Test
    fun schoolHostWhitelistAcceptsRootAndSubdomainsOnly() {
        listOf("xjtu.edu.cn", "jwxt.xjtu.edu.cn", "a.b.xjtu.edu.cn", "XJTU.EDU.CN", "Jwxt.Xjtu.Edu.Cn", "jwxt.xjtu.edu.cn.").forEach {
            assertTrue(isSchoolHost(it), it)
        }
        listOf(
            "", " ", null, "edu.cn", "xjtu.edu", "notxjtu.edu.cn", "evilxjtu.edu.cn",
            "xjtu.edu.cn.evil.com", "jwxt.xjtu.edu.cn.evil.com", "xjtu.edu.cn@evil.com",
            "jwxt.xjtu.edu.cn:8080", "202.117.17.144", "example.com",
        ).forEach { assertFalse(isSchoolHost(it), it.toString()) }
    }

    @Test
    fun schoolLinkTargetPreservesRawQueryFragmentAndRejectsInvalidUrls() {
        val url = "https://jwxt.xjtu.edu.cn/cjcx?xq=2025-2026-1&wd=成绩#top"
        val route = schoolLinkTarget(url)
        assertNotNull(route)
        assertEquals(url, route.url)
        assertTrue(route.external)
        assertNull(route.loginType)
        assertEquals("https://xjtu.edu.cn/", schoolLinkTarget("https://xjtu.edu.cn/")?.url)
        assertEquals("https://JWXT.xjtu.edu.cn/Path?A=B#C", schoolLinkTarget("https://JWXT.xjtu.edu.cn/Path?A=B#C")?.url)

        listOf(
            "https://user@jwxt.xjtu.edu.cn/",
            "https://user:pass@jwxt.xjtu.edu.cn/",
            "https://@jwxt.xjtu.edu.cn/",
            "https://jwxt.xjtu.edu.cn:99999/",
            "https://jwxt.xjtu.edu.cn:0/",
            "https://jwxt.xjtu.edu.cn:abc/",
            "https://jwxt.xjtu.edu.cn\\evil.com/",
            "https://jwxt.xjtu.edu.cn/\u0000bad",
            "https://notxjtu.edu.cn/",
            "https://xjtu.edu.cn.evil.com/",
            "https://example.com/?next=https://jwxt.xjtu.edu.cn/",
            "javascript:alert(1)",
            "file:///etc/hosts",
            "xjtu://schedule",
            "ftp://jwxt.xjtu.edu.cn/",
            "data:text/html,hi",
            "",
            "   ",
        ).forEach { assertNull(schoolLinkTarget(it), it) }
    }

    @Test
    fun malformedEscapesAndSpacesInPathOrQueryStillOpen() {
        listOf(
            "https://jwxt.xjtu.edu.cn/a?q=%u4e2d%u6587",
            "https://jwxt.xjtu.edu.cn/a?rate=100%",
            "https://jwxt.xjtu.edu.cn/a#50%",
            "https://jwxt.xjtu.edu.cn/%zz",
            "https://jwxt.xjtu.edu.cn/a b",
        ).forEach { assertEquals(it, schoolLinkTarget(it)?.url, it) }
        assertTrue(isXjtuLinksNavigation("https://xjtu-links.com/?q=%u4e2d"))
        // 省协议时浏览器收到的仍是用户给的写法；http 升级时中文补转义、锚点原样
        assertEquals(SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/a?q=%u4e2d"), parseSchoolLinkInput("jwxt.xjtu.edu.cn/a?q=%u4e2d"))
        assertEquals("https://jwxt.xjtu.edu.cn/%E4%B8%AD?q=%u4e2d#中", schoolLinkTarget("http://jwxt.xjtu.edu.cn/中?q=%u4e2d#中")?.url)
        assertEquals(clipboardTargetKey("https://jwxt.xjtu.edu.cn/?q=%E4%B8%AD"), clipboardTargetKey("jwxt.xjtu.edu.cn/?q=中"))
    }

    @Test
    fun textGluedToHostIsNotASchoolLink() {
        listOf(
            "教务系统：jwxt.xjtu.edu.cn", "https://教务：jwxt.xjtu.edu.cn/", "https://evil.com／.xjtu.edu.cn/",
            "https://evil.com＠a.xjtu.edu.cn/", "https://evil.com？.xjtu.edu.cn/", "https://evil.com%2f.xjtu.edu.cn/",
            "https://a..xjtu.edu.cn/", "https://.xjtu.edu.cn/",
        ).forEach {
            assertNull(schoolLinkTarget(it), it)
            assertNull(clipboardSchoolLink(it), it)
        }
        assertEquals("https://jwxt．xjtu｡edu。cn/a", schoolLinkTarget("https://jwxt．xjtu｡edu。cn/a")?.url)
        assertEquals("https://jwxt.xjtu.edu.cn/a", clipboardTargetKey("https://jwxt．xjtu｡edu。cn/a"))
    }

    @Test
    fun loginRelayTargetKeepsOddEscapesAndSpaces() {
        val login = "https://login.xjtu.edu.cn/cas/login?service="
        fun unwrapped(service: String) = unwrapLoginRelay(login + service)
        assertEquals("https://jwxt.xjtu.edu.cn/a?q=%u4e2d", unwrapped("https%3A%2F%2Fjwxt.xjtu.edu.cn%2Fa%3Fq%3D%25u4e2d"))
        assertEquals("https://jwxt.xjtu.edu.cn/a?t=2025-01-01%2008:00", unwrapped("https%3A%2F%2Fjwxt.xjtu.edu.cn%2Fa%3Ft%3D2025-01-01+08%3A00"))
        assertEquals("https://jwxt.xjtu.edu.cn/%E6%88%90%E7%BB%A9", unwrapped("https%3A%2F%2Fjwxt.xjtu.edu.cn%2F%E6%88%90%E7%BB%A9"))
        assertNull(unwrapped("%zz"))
        assertNull(unwrapped("https%3A%2F%2Fevil.com%EF%BC%8F.xjtu.edu.cn%2F"))
        // 参数名区分大小写；空值不往下找，没有值的继续找
        val target = "https://jwxt.xjtu.edu.cn/z"
        assertNull(unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login?SERVICE=$target"))
        assertNull(unwrapLoginRelay("$login&redirect_uri=$target"))
        assertEquals(target, unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login?service&redirect_uri=$target"))
    }

    @Test
    fun httpLinksUpgradeToHttpsWhilePreservingEncodingAndPorts() {
        assertEquals(
            "https://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top",
            schoolLinkTarget("http://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top")?.url,
        )
        assertEquals("https://xjtu.edu.cn/", schoolLinkTarget("http://xjtu.edu.cn/")?.url)
        assertEquals("https://xjtu.edu.cn/", schoolLinkTarget("http://xjtu.edu.cn:80/")?.url)
        assertEquals("https://xjtu.edu.cn:8443/a", schoolLinkTarget("http://xjtu.edu.cn:8443/a")?.url)
        assertEquals("https://jwxt.xjtu.edu.cn/a", schoolLinkTarget("http://jwxt.xjtu.edu.cn:/a")?.url)
        assertEquals("https://jwxt.xjtu.edu.cn:80/a", schoolLinkTarget("https://jwxt.xjtu.edu.cn:80/a")?.url)
        assertTrue(schoolLinkTarget("http://jwxt.xjtu.edu.cn/")!!.external)
        assertEquals(
            AppRoute.Browser("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", external = true),
            schoolLinkTarget("http://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fjwxt.xjtu.edu.cn%2Fjwapp%2Fsys%2Fhomeapp%2Findex.do"),
        )
    }

    @Test
    fun fullwidthDotHostIsCanonicalizedBeforeGateCheck() {
        val rootOnly = mapOf("xjtu.edu.cn" to 1, "*.xjtu.edu.cn" to 0)
        val denySub: (String?) -> SchoolLinkGate = { h -> schoolLinkGate(h, true, rootOnly) }
        val fullwidth = "https://login\u3002xjtu.edu.cn/cas/login?service=https%3A%2F%2Fxjtu.edu.cn%2Fportal"
        assertNull(schoolLinkTarget(fullwidth, denySub))

        val wildcard = mapOf("xjtu.edu.cn" to 0, "*.xjtu.edu.cn" to 1)
        val allowSub: (String?) -> SchoolLinkGate = { h -> schoolLinkGate(h, true, wildcard) }
        val opened = schoolLinkTarget(fullwidth, allowSub)
        assertNotNull(opened)
        assertTrue(opened.external)
        assertNotNull(schoolLinkTarget(fullwidth) { SchoolLinkGate.UNKNOWN })
    }

    @Test
    fun loginRelayUnwrappingHandlesChainsExactPathsAndSafetyChecks() {
        val cas = "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Flogin.xjtu.edu.cn%2Fcas%2Foauth2.0%2FcallbackAuthorize%3Fclient_id%3D1675%26redirect_uri%3Dhttps%253A%252F%252Forg.xjtu.edu.cn%252Fopenplatform%252Foauth%252Fauthorizesw%253Fredirect_uri%253Dhttps%253A%252F%252Fjwxt.xjtu.edu.cn%252Fjwapp%252Fsys%252Fhomeapp%252Findex.do%26response_type%3Dcode%26client_name%3DCasOAuthClient"
        assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do", unwrapLoginRelay(cas))
        assertEquals("https://gste.xjtu.edu.cn/login.do", unwrapLoginRelay("https://cas.xjtu.edu.cn/login?TARGET=https%3A%2F%2Fgste.xjtu.edu.cn%2Flogin.do"))
        assertEquals("https://ss.xjtu.edu.cn/", unwrapLoginRelay("https://org.xjtu.edu.cn/openplatform/oauth/authorize?appId=1659&redirectUri=https%3A%2F%2Fss.xjtu.edu.cn%2F"))
        assertEquals(
            "https://jwxt.xjtu.edu.cn/cjcx?xqdm=2025-2026-1&wd=%E6%88%90%E7%BB%A9#top",
            unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fjwxt.xjtu.edu.cn%2Fcjcx%3Fxqdm%3D2025-2026-1%26wd%3D%25E6%2588%2590%25E7%25BB%25A9%23top"),
        )
        // 大小写与末尾斜杠容忍，但子串路径不命中
        assertEquals("https://jwxt.xjtu.edu.cn/x", unwrapLoginRelay("https://LOGIN.XJTU.EDU.CN/cas/login/?service=https%3A%2F%2Fjwxt.xjtu.edu.cn%2Fx"))
        assertNull(unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login/help?service=https%3A%2F%2Fjwxt.xjtu.edu.cn%2Fx"))
        // 非法目标、http 目标、带 userinfo 与自引用环路必须放弃
        assertNull(unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fevil.example%2Fsteal"))
        assertNull(unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login?service=http%3A%2F%2Fjwxt.xjtu.edu.cn%2F"))
        assertNull(unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fuser%40jwxt.xjtu.edu.cn%2F"))
        assertNull(unwrapLoginRelay("https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Flogin.xjtu.edu.cn%2Fcas%2Flogin"))
        // 还原后目标域明确未批准时保留原中转地址
        val wildcardApproved = mapOf("xjtu.edu.cn" to 0, "*.xjtu.edu.cn" to 1)
        val toRoot = "https://login.xjtu.edu.cn/cas/login?service=https%3A%2F%2Fxjtu.edu.cn%2Fportal"
        assertEquals(toRoot, schoolLinkTarget(toRoot) { host -> schoolLinkGate(host, true, wildcardApproved) }?.url)
    }

    @Test
    fun schoolLinkInputAndClipboardRulesMatchExpectedBehavior() {
        assertEquals(SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/"), parseSchoolLinkInput("  jwxt.xjtu.edu.cn/  "))
        assertEquals(SchoolLinkInput.Open("https://xjtu.edu.cn"), parseSchoolLinkInput("xjtu.edu.cn"))
        assertEquals(
            SchoolLinkInput.Open("https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do"),
            parseSchoolLinkInput("login.xjtu.edu.cn/cas/login?service=https://jwxt.xjtu.edu.cn/jwapp/sys/homeapp/index.do"),
        )
        assertTrue(parseSchoolLinkInput("   ") is SchoolLinkInput.Invalid)
        assertTrue(parseSchoolLinkInput("ftp://jwxt.xjtu.edu.cn/") is SchoolLinkInput.Invalid)
        assertTrue(parseSchoolLinkInput("https://example.com/") is SchoolLinkInput.Invalid)

        assertEquals("https://JWXT.XJTU.EDU.CN/cjcx?xq=1", clipboardSchoolLink("JWXT.XJTU.EDU.CN/cjcx?xq=1"))
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", clipboardTargetKey("http://JWXT.XJTU.EDU.CN:80/cjcx?xq=1"))
        assertEquals("https://jwxt.xjtu.edu.cn/cjcx?xq=1", clipboardTargetKey("JWXT.XJTU.EDU.CN/cjcx?xq=1"))
        assertEquals("jwxt.xjtu.edu.cn…", clipboardLinkDisplay("https://JWXT.XJTU.EDU.CN./cjcx"))
        assertEquals("剪贴板校园链接：jwxt.xjtu.edu.cn…", clipboardLinkBubbleText("https://jwxt.xjtu.edu.cn/cjcx?xq=1"))
        assertEquals("not a url…", clipboardLinkDisplay("not a url"))
        assertNull(clipboardSchoolLink("http://202.117.17.144:8080/web/pay/show.html?id=1"))

        val a = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
        assertEquals(ClipboardLinkHit(a, 100L), announceableClipboardLink(a, 100L, null, 0L))
        assertNull(announceableClipboardLink("http://jwxt.xjtu.edu.cn/cjcx?xq=1", 100L, a, 100L))
        assertEquals(ClipboardLinkHit(a, 200L), announceableClipboardLink(a, 200L, a, 100L))
    }

    @Test
    fun navigationSessionCookieAndSummaryHelpersWorkCrossPlatform() {
        assertTrue(isXjtuLinksNavigation("https://xjtu-links.com/"))
        assertTrue(isXjtuLinksNavigation("xjtu-links.com"))
        assertFalse(isXjtuLinksNavigation("https://xjtu-links.com.example.org/"))
        assertTrue(browserCarriesCampusSession("org.xjtu.edu.cn", "202.117.17.144", "https://org.xjtu.edu.cn/"))
        assertTrue(browserCarriesCampusSession(null, null, "https://www.xjtu-links.com/#/home"))
        assertFalse(browserCarriesCampusSession("example.com", null, "https://example.com/"))
        assertEquals(
            listOf("jwxt.xjtu.edu.cn", "202.117.17.144"),
            browserCookieDomains(listOf("JWXT.XJTU.EDU.CN", "evil.example", "202.117.17.144"), restrictToSchool = true),
        )

        val partial = summarizeSchoolLinks(true, mapOf("xjtu.edu.cn" to SchoolDomainState.SELECTED))
        assertEquals(SchoolLinksStatus.PARTIAL, partial.status)
        assertEquals(1, partial.approvedHosts)
        assertEquals(2, partial.totalHosts)
        assertNotEquals("已设为默认打开", schoolLinksCopy(partial).title)
        assertEquals(SchoolLinksStatus.UNKNOWN, summarizeSchoolLinks(null, null).status)
        assertTrue(isSamsungManufacturer(" Samsung "))
        assertFalse(isSamsungManufacturer("Xiaomi"))
        assertNull(browserLoadErrorMessage(false, -8))
        assertTrue(browserLoadErrorMessage(true, -8)!!.contains("超时"))
    }

    @Test
    fun schoolCookieHostsAndKeepOutOfWebViewMatchPolicy() {
        assertEquals(16, SCHOOL_COOKIE_HOSTS.size)
        assertEquals(
            setOf(
                "login.xjtu.edu.cn", "cas.xjtu.edu.cn", "org.xjtu.edu.cn",
                "jwxt.xjtu.edu.cn", "ywtb.xjtu.edu.cn",
                "kq.xjtu.edu.cn", "bk-kq.xjtu.edu.cn", "yjs-kq.xjtu.edu.cn",
                "ncard.xjtu.edu.cn", "rg.lib.xjtu.edu.cn", "jwapp.xjtu.edu.cn",
                "lg.xjtu.edu.cn", "lms-new.xjtu.edu.cn", "lms-h5.xjtu.edu.cn", "webvpn.xjtu.edu.cn",
                "identity1.xjtu.edu.cn",
            ),
            SCHOOL_COOKIE_HOSTS.toSet(),
        )
        assertFalse(keepOutOfWebView("TGC", null, "login.xjtu.edu.cn"))
        assertFalse(keepOutOfWebView("TGC", ".cas.xjtu.edu.cn", "cas.xjtu.edu.cn"))
        assertTrue(keepOutOfWebView("SESSION", null, "login.xjtu.edu.cn"))
        assertTrue(keepOutOfWebView("SESSION", " LOGIN.XJTU.EDU.CN ", "login.xjtu.edu.cn"))
        assertTrue(keepOutOfWebView("JSESSIONID", null, "cas.xjtu.edu.cn."))
        assertTrue(keepOutOfWebView("CASTGC_EXTRA", "cas.xjtu.edu.cn", "cas.xjtu.edu.cn"))
        assertFalse(keepOutOfWebView("SESSION", ".xjtu.edu.cn", "login.xjtu.edu.cn"))
        assertFalse(keepOutOfWebView("SESSION", "xjtu.edu.cn", "cas.xjtu.edu.cn"))
        assertFalse(keepOutOfWebView("SESSION", null, "identity1.xjtu.edu.cn"))
        assertFalse(keepOutOfWebView("JSESSIONID", "jwxt.xjtu.edu.cn", "jwxt.xjtu.edu.cn"))
    }
}
