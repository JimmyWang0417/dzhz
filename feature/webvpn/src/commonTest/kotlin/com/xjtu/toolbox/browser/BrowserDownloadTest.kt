package com.xjtu.toolbox.browser

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrowserDownloadTest {
    @BeforeTest
    fun setUp() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
    }

    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }
    private val url = "https://example.org/path/a+b%20c.pdf?next=/private/token#secret"
    private val header = "attachment; filename=backup.pdf; filename*=UTF-8''%E4%B8%AD%E6%96%87+.pdf"

    @Test fun controlledPagesNeverStartDownloadsOrOfferToForwardLinks() {
        for (value in listOf(url, "http://example.org/a", "blob:$url")) {
            assertEquals(BrowserDownload.Ignore, browserDownload(value, controlled = true))
        }
        for (value in listOf("data:text/plain,example", "file:///local", "intent://example")) {
            assertEquals(BrowserDownload.Ignore, browserDownload(value, controlled = false))
        }
        assertEquals(BrowserDownload.Blob, browserDownload("blob:$url", controlled = false))
    }

    @Test fun finalResponseGivesCertificatesAndAttachmentsUsableExtensionsOnBothHosts() {
        val url = "https://school.example/download.jsp?codeValue=secret"
        val suggestion = (browserDownload(url, false, suggestedName = "download.jsp?codeValue=secret") as BrowserDownload.Http).fileName
        assertEquals("download.pdf", browserDownloadSaveName(suggestion, "application/pdf"))
        assertEquals("download.pdf", browserDownloadFileName(null, url, "guess", "Application/PDF; name=secret"))
        assertEquals("在读证明.pdf", browserDownloadFileName("attachment; filename=在读证明", url, "guess", "application/pdf"))
        assertEquals("文件.pdf", browserDownloadSaveName("download.jsp?codeValue=secret", "application/pdf"))
        assertEquals("报名表.xlsx", browserDownloadSaveName("报名表", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertEquals("附件.doc", browserDownloadSaveName("附件.DO", "application/msword"))
    }

    @Test fun extensionHintsNeverReplaceDocumentFormatsOrInventUnknownTypes() {
        for (name in listOf("证明.PDF", "附件.zip", "笔记.tar.gz", "signed.pdf.jsp", "原件.caj")) {
            assertEquals(name, browserDownloadSaveName(name, "application/pdf"))
        }
        for (mime in listOf(null, "", "application/octet-stream", "text/html", "application/pdf.exe", "application/pdf\nprivate")) {
            assertEquals("download.jsp", browserDownloadSaveName("download.jsp", mime))
        }
        val long = "证".repeat(85)
        assertEquals(long, browserDownloadSaveName(long, "application/pdf"))
    }

    @Test fun serverNamesWinAndPromptsNeverIncludeTheAddress() {
        val file = browserDownload(url, false, header, "guess") as BrowserDownload.Http
        assertEquals("开始下载 中文+.pdf", file.startMessage)
        assertEquals("已保存 中文+.pdf", browserDownloadResult(file.fileName))
        assertEquals("文件已保存，下载记录写入失败", browserDownloadResult(file.fileName, recorded = false))
        assertEquals("下载失败", browserDownloadResult(null, recorded = false))
        assertEquals("下载失败", browserDownloadResult(null))
        assertEquals(file.fileName, browserDownloadFileName(header, url, "guess"))
        assertEquals(BrowserDownload.Http("guess"), browserDownload(url, false, suggestedName = "guess"))
        assertEquals("a+b c.pdf", browserDownloadFileName(null, url, "guess"))
        assertEquals("fallback", browserDownloadFileName(null, "https://example.org/?q=/secret", "fallback"))
    }

    @Test fun dispositionSupportsLegacyNamesAndRejectsPathAndControlCharacters() {
        fun name(value: String) = browserDownloadFileName("attachment; $value", url, "backup")
        val latin1 = "中文.txt".encodeToByteArray().map { (it.toInt() and 255).toChar() }.joinToString("")
        assertEquals("中文.txt", name("filename=$latin1"))
        assertEquals("a;b.pdf", name("filename=\"a;b.pdf\""))
        assertEquals("____.docx", name("filename=\"????.docx\""))
        assertEquals("ok.pdf", name("filename*=UTF-8''%ZZ; filename=ok.pdf"))
        assertEquals(".._a_b_c.pdf", name("filename=\"../a\u202eb\nc.pdf\""))
        assertEquals("a+b c.pdf", name("filename=.."))
        assertEquals("a_b;c.pdf", name("filename=\"a\\\"b;c.pdf\""))
        assertEquals("actual.pdf", name("note=\"x;filename*=UTF-8''wrong.pdf\"; filename=actual.pdf"))
        assertEquals("中文.pdf", name("filename=\"a;b\"; filename*=UTF-8'zh'%E4%B8%AD%E6%96%87.pdf"))
        assertEquals("a+b c.pdf", name("filename=\"unfinished.pdf"))
    }

    @Test fun webSuggestionsHeadersAndFallbacksNeverExposeDownloadAddresses() {
        val root = "https://school.example/?codeValue=secret"
        for (unsafe in listOf(
            "https://school.example/path/secret", "//school.example/secret",
            "download.jsp?codeValue=secret", "download.jsp_CodeValue=secret", "jsessionid=secret",
            "download.jsp%3FcodeValue%3Dsecret", "https%253A%252F%252Fschool.example%252Fsecret",
            "%ZZ%3Ftoken%3Dsecret", "report#ticket=secret",
        )) {
            val suggestion = browserDownload(root, false, suggestedName = unsafe) as BrowserDownload.Http
            assertEquals("文件", suggestion.fileName)
            assertEquals("开始下载 文件", suggestion.startMessage)
            assertEquals("文件已保存", browserDownloadResult(unsafe))
            assertEquals("开始下载文件", BrowserDownload.Http(unsafe).startMessage)
            val disposition = "attachment; filename=\"$unsafe\""
            assertEquals(BrowserDownload.Http("safe.pdf"), browserDownload(root, false, disposition, "safe.pdf"))
            assertEquals("download", browserDownloadFileName(disposition, root, unsafe))
            assertEquals("a+b c.pdf", browserDownloadFileName(disposition, url, unsafe))
        }
        val extended = "attachment; filename=safe.pdf; filename*=UTF-8''download.jsp%3FcodeValue%3Dsecret"
        assertEquals("safe.pdf", browserDownloadFileName(extended, root, "guess"))
        assertEquals("safe.pdf", browserDownloadFileName(null,
            "https://school.example/download.jsp%3FcodeValue%3Dsecret", "safe.pdf"))
        assertEquals(BrowserDownload.Http("100% + C#.pdf"), browserDownload(root, false, suggestedName = "100% + C#.pdf"))
    }

    @Test fun onlyCaptchaAuthorizedCmsLinksAreInterceptedBeforeLoading() {
        val page = "https://dean.xjtu.edu.cn/system/_content/download.jsp?owner=1"
        assertFalse(isBrowserOneShotDownload(page))
        assertTrue(isBrowserOneShotDownload("$page&codeValue=test"))
        assertTrue(isBrowserOneShotDownload("https://example.org/?urltype=news.DownloadAttachUrl&codeValue=test"))
        assertFalse(isBrowserOneShotDownload("https://example.org/?codeValue=test"))
        assertTrue(isBrowserOneShotDownload("$page&CODEVALUE=ab12#section"))
        for (suffix in listOf(
            "&codeValue=", "&codeValue=#section", "#codeValue=test", "#/result?codeValue=test",
            "&notCodeValue=test", "&return=/next?codeValue=test",
        )) assertFalse(isBrowserOneShotDownload(page + suffix), suffix)
        assertFalse(isBrowserOneShotDownload("https://example.org/?codeValue=test#downloadAttach"))
    }

    @Test fun invalidUtf8CannotOverrideTheUsableFilenameOrItsExtension() {
        for (invalid in listOf("%FF", "%E4%B8", "%C0%AF")) {
            val broken = "attachment; filename*=UTF-8''$invalid.txt"
            val withBackup = "$broken; filename=\"课程.pdf\""
            assertEquals(BrowserDownload.Http("课程.pdf"), browserDownload(url, false, withBackup, "guess"))
            assertEquals("课程.pdf", browserDownloadFileName(withBackup, url, "guess"))
            assertEquals(BrowserDownload.Http("guess"), browserDownload(url, false, broken, "guess"))
            assertEquals("a+b c.pdf", browserDownloadFileName(broken, url, "guess"))
        }
    }

    @Test fun onlyTheCmsEndpointOrItsActualUrlTypeCountsAsAnAttachment() {
        val root = "https://dean.xjtu.edu.cn/"
        for (path in listOf(
            "system/_content/download.jsp?codeValue=one",
            "download.jsp;jsessionid=example?codeValue=two",
            "index?codeValue=test&URLTYPE=news.DownloadAttachUrl",
        )) assertTrue(isBrowserOneShotDownload(root + path))
        for (path in listOf(
            "notdownload.jsp?codeValue=one", "download.jsp/preview?codeValue=one",
            "download.jsp.html?codeValue=one", "index?codeValue=downloadattach",
            "index?next=news.DownloadAttachUrl&codeValue=one",
            "index?return=/page?urltype=news.DownloadAttachUrl&codeValue=one",
        )) assertFalse(isBrowserOneShotDownload(root + path))
        assertFalse(isBrowserOneShotDownload("intent://school.example/download.jsp?codeValue=one"))
    }
}
