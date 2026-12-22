package com.xjtu.toolbox.browser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrowserExternalActionTest {
    private val site = "https://fixture.xjtu.edu.cn/contacts"

    @Test fun dialPadOnly() {
        assertEquals("+862912345678", browserDialNumber(site, "Tel:+86 29-12345678"))
        assertEquals("+862912345678", browserDialNumber(site, "tel:%2b86%2029%2D12345678"))
        assertEquals("+123", browserDialNumber(site, "tel:+%31%32%33"))
        assertEquals("123", browserDialNumber(site, "tel:123"))
        for (invalid in listOf("tel:12", "tel:*123#", "tel:123;ext=4", "tel:123\n", "tel:%23123",
            "tel:123%23", "tel:123%0a", "tel:%252B123", "tel:123%3B456", "tel:123%FF", "tel:123%2",
            "tel:123?x=1", "tel:++123", "sms:123", "tel:１２３", "tel:" + "0".repeat(21))) {
            assertNull(browserDialNumber(site, invalid))
        }
    }

    @Test fun rootFallbackUsesAnExplicitPathWithoutChangingTheOriginalSuffix() {
        fun fallback(encoded: String) =
            browserIntentFallback(site, "intent://app/#Intent;S.browser_fallback_url=$encoded;end")
        val root = "https%3A%2F%2Fnews.xjtu.edu.cn"
        assertEquals("https://news.xjtu.edu.cn/", fallback(root))
        assertEquals("https://news.xjtu.edu.cn/?a=1+2&a=3#/home", fallback("$root%3Fa%3D1%2B2%26a%3D3%23/home"))
        assertEquals("https://news.xjtu.edu.cn/#/home", fallback("$root%23/home"))
        assertEquals("https://news.xjtu.edu.cn//a", fallback("$root%2F%2Fa"))
        for (bad in listOf("$root%3Fticket%3Dtest", "$root%23token%3Dtest", "$root%3A443",
            "$root.example.org", "$root%40other.example", "$root%2F%FF", "https%3A%2F%2Fxjtu.edu.cn")) {
            assertNull(fallback(bad), bad)
        }
    }

    @Test fun blockPrivateOrExternalSource() {
        for (source in listOf("http://fixture.xjtu.edu.cn", "https://xjtu.edu.cn.example.org",
            "https://name@xjtu.edu.cn", "$site?ticket=test", "$site#token=test")) {
            assertNull(browserDialNumber(source, "tel:123"))
        }
    }

    @Test fun sameDocumentGestureRequiresBothAddressesToBePublic() {
        val document = BrowserDocument(site)
        val changed = "$site#/phone"
        document.history(changed)
        assertEquals(true, document.acceptsGestureFrom(changed))
        assertEquals(false, document.acceptsGestureFrom(site))
        assertEquals(site, document.url)
        document.history("$site?ticket=old")
        assertEquals(false, document.acceptsGestureFrom(document.actionLocation))
        document.navigate("$site?ticket=old")
        document.history(changed)
        assertEquals(false, document.acceptsGestureFrom(changed))
    }

    @Test fun fallbackIsOnlyAWebNavigation() {
        val prefix = "intent://example/page#Intent;scheme=example;package=example;S.browser_fallback_url="
        val encoded = "https%3A%2F%2Fnews.xjtu.edu.cn%2Fpage%3Fa%3D1%2B2"
        val link = "$prefix$encoded;end"
        assertEquals("https://news.xjtu.edu.cn/page?a=1+2", browserIntentFallback(site, link))
        for (bad in listOf("http://news.xjtu.edu.cn/page", "https://news.xjtu.edu.cn.example.org/",
            "https://user@news.xjtu.edu.cn/page", "https://news.xjtu.edu.cn/page%0A", "%ZZ", "tel:123",
            "https://news.xjtu.edu.cn/page?ticket=abc", "https://news.xjtu.edu.cn:444/page",
            "$encoded;S.browser_fallback_url=$encoded", "$encoded;SEL")) {
            assertNull(browserIntentFallback(site, "$prefix$bad;end"), bad)
        }
        assertNull(browserIntentFallback(site, link.removeSuffix(";end")))
        assertNull(browserIntentFallback("https://outside.example.org/", link))
        assertNull(browserIntentFallback("$site?token=test", link))
    }
}
