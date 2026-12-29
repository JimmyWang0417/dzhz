package com.xjtu.toolbox.webvpn

import com.xjtu.toolbox.browser.BrowserDestination
import com.xjtu.toolbox.browser.BrowserDocument
import com.xjtu.toolbox.browser.BrowserDownload
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.browser.browserDownload
import com.xjtu.toolbox.browser.browserDownloadResult
import com.xjtu.toolbox.browser.browserHost
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.webvpn.l10n.WebVpnStrings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebVpnL10nTest {
    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }

    @Test
    fun switchesBetweenZhAndEnAcrossConverterAndBrowserHelpers() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val zh = WebVpnStrings.current
        assertEquals("WebVPN", zh.title)
        assertEquals("浏览器", BrowserDocument("https://example.org").title)
        assertEquals("无法转换为 WebVPN 地址", BrowserDestination.CONVERSION_ERROR)
        assertEquals("小程序链接请用外部浏览器打开", BrowserPreferences.pageHint(browserHost("https://servicewechat.com/")))
        assertEquals("开始下载 report.pdf", BrowserDownload.Http("report.pdf").startMessage)
        assertEquals("已保存 report.pdf", browserDownloadResult("report.pdf"))
        assertEquals("下载失败", browserDownloadResult(null))
        assertEquals("图书馆", WebVpnSites.campus(zh).first().name)
        assertEquals("问小岱", zh.askAgent)

        AppLocale.overrideForTest(ResolvedLanguage.EN)
        val en = WebVpnStrings.current
        assertEquals("WebVPN", en.title)
        assertEquals("Browser", BrowserDocument("https://example.org").title)
        assertEquals("Unable to convert to a WebVPN URL", BrowserDestination.CONVERSION_ERROR)
        assertEquals("Open mini-program links in an external browser", BrowserPreferences.pageHint(browserHost("https://servicewechat.com/")))
        assertEquals("Downloading report.pdf", BrowserDownload.Http("report.pdf").startMessage)
        assertEquals("Saved report.pdf", browserDownloadResult("report.pdf"))
        assertEquals("Download failed", browserDownloadResult(null))
        assertEquals("Library", WebVpnSites.campus(en).first().name)
        assertTrue(en.askAgent.startsWith("Ask "))
        assertTrue("Xiaodai" in en.askAgent)
        assertEquals("file", (browserDownload("https://example.org/", controlled = false) as BrowserDownload.Http).fileName)
    }

    @Test
    fun friendlyErrorUiTextAndTbdCountsFollowActiveLanguage() {
        val err = FriendlyError.uiText(RuntimeException("boom")) { WebVpnStrings.of(it).actionConvert }
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        assertTrue("转换失败" in err.resolve())
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertTrue("Failed to convert" in err.resolve())

        assertEquals(0, WebVpnStrings.tbdCount(ResolvedLanguage.ZH_CN))
        assertEquals(1, WebVpnStrings.tbdCount(ResolvedLanguage.EN))
        assertTrue(WebVpnStrings.hasTbd(ResolvedLanguage.EN))
    }
}
