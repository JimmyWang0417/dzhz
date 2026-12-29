package com.xjtu.toolbox.browser

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class BrowserDocumentTest {
    @BeforeTest
    fun setUp() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
    }

    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }
    private val gateway = "https://webvpn.example/gateway/notice"
    private val link = "https://campus.example/notice"

    @Test fun gatewayAndPlaceholderTitlesAreNotForwarded() {
        val page = BrowserDocument(gateway)
        for (title in listOf(null, "   ", "浏览器", gateway, link, "HTTPS://host.example/login?ticket=old")) {
            page.receiveTitle(title)
            assertEquals("", page.shareTitle(link))
        }
        page.receiveTitle("  教务通知  ")
        assertEquals("教务通知", page.shareTitle(link))
    }

    @Test fun aDifferentDocumentNeverInheritsTheLastTitle() {
        val page = BrowserDocument(link)
        page.receiveTitle("我的资料")
        page.navigate("$link#part2")
        assertEquals("我的资料", page.title)
        page.navigate("$link?id=2")
        assertEquals("浏览器", page.title)
        assertEquals("", page.shareTitle(page.url))
        page.receiveTitle("第二页")
        page.navigate(page.url)
        assertEquals("第二页", page.title)
        page.navigate(gateway)
        assertEquals("", page.shareTitle(link))
    }

    @Test fun historyChangesActionsWithoutChangingTheLoadOrSessionDestination() {
        val page = BrowserDocument(link)
        page.receiveTitle("old")
        page.history("$link/2")
        assertEquals(link, page.url)
        assertEquals("浏览器", page.title)
        page.receiveTitle("new")
        for (rejected in listOf("https://other.example/", "https://campus.example:444/test",
            "https://user@campus.example/", "http://campus.example/", "file:///tmp", "$link/a b")) {
            page.history(rejected)
            assertEquals("$link/2", page.actionLocation)
            assertEquals("new", page.title)
        }
        page.history("$link/2#answers")
        assertEquals("$link/2#answers", page.actionLocation)
        assertEquals("new", page.title)
        page.navigate(link)
        assertEquals(link, page.actionLocation)
    }
}
