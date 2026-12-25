package com.xjtu.toolbox.zyxf

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class ZyxfDownloaderTest {

    @Test
    fun cmsOneShot_requiresCodeValueOnDownloadJsp() {
        val withCode =
            "https://dean.xjtu.edu.cn/system/_content/download.jsp?urltype=news.DownloadAttachUrl&owner=1&wbfileid=2&codeValue=ab12"
        val captchaPage =
            "https://dean.xjtu.edu.cn/system/_content/download.jsp?urltype=news.DownloadAttachUrl&owner=1&wbfileid=2"
        assertTrue(isCmsOneShotDownload(withCode))
        assertFalse(isCmsOneShotDownload(captchaPage))
        assertFalse(isCmsOneShotDownload("https://dean.xjtu.edu.cn/info/1092/10439.htm"))
    }

    @Test
    fun htmlBodyWithoutDisposition_isRejected() {
        val html = "<!DOCTYPE html><html><title>附件下载</title></html>".toByteArray()
        assertTrue(isHtmlDisguisedAsFile("text/html;charset=UTF-8", null, html))
        assertFalse(
            isHtmlDisguisedAsFile(
                "application/octet-stream",
                "attachment; filename=\"a.docx\"",
                html,
            )
        )
        assertFalse(
            isHtmlDisguisedAsFile(
                "application/pdf",
                null,
                "%PDF-1.4".toByteArray(),
            )
        )
    }

    @Test
    fun cmsOneShot_onlyOnSchoolHosts() {
        val query = "download.jsp?urltype=news.DownloadAttachUrl&codeValue=ab12"
        assertTrue(isCmsOneShotDownload("https://webvpn.xjtu.edu.cn/http/abc/$query"))
        assertFalse(isCmsOneShotDownload("https://example.com/$query"))
        assertFalse(isCmsOneShotDownload("https://notxjtu.edu.cn/$query"))
        assertFalse(isCmsOneShotDownload("https://xjtu.edu.cn.example.com/$query"))
    }

    /** 按表回跳转，记下每一跳带的 Cookie。 */
    private fun hops(start: String, redirects: Map<String, String>, cookieFor: (String) -> String? = { null }): List<Pair<String, String?>> {
        val seen = mutableListOf<Pair<String, String?>>()
        val http = okhttp3.OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val url = chain.request().url.toString()
            seen += url to chain.request().header("Cookie")
            val next = redirects[url]
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).message("x")
                .code(if (next == null) 200 else 302)
                .apply { next?.let { header("Location", it) } }
                .body(okhttp3.ResponseBody.create(null, "ok")).build()
        }.build()
        ZyxfDownloader.open(start, null, "session=1", null, cookieFor, http).close()
        return seen
    }

    @Test
    fun redirect_keepsCookieOnSameSiteOnly() {
        val seen = hops("https://a.xjtu.edu.cn/f", mapOf(
            "https://a.xjtu.edu.cn/f" to "/g",
            "https://a.xjtu.edu.cn/g" to "https://b.xjtu.edu.cn/h",
            "https://b.xjtu.edu.cn/h" to "https://example.com/i",
        )) { if ("b.xjtu.edu.cn" in it) "other=2" else null }
        assertTrue(seen.map { it.second } == listOf("session=1", "session=1", "other=2", null), seen.toString())
    }

    @Test
    fun redirect_downgradeDropsCookie() {
        val seen = hops("https://a.xjtu.edu.cn/f", mapOf("https://a.xjtu.edu.cn/f" to "http://a.xjtu.edu.cn/f")) { "leak=1" }
        assertTrue(seen.last().second == null, seen.toString())
    }

    /** 起点就是 http、中途走过 https：再落回 http 时，原来那份和现取的都不带。 */
    @Test
    fun redirect_downgradeAfterHttpsHopDropsCookie() {
        val seen = hops("http://a.xjtu.edu.cn/f", mapOf(
            "http://a.xjtu.edu.cn/f" to "https://b.xjtu.edu.cn/g",
            "https://b.xjtu.edu.cn/g" to "http://b.xjtu.edu.cn/h",
            "http://b.xjtu.edu.cn/h" to "http://a.xjtu.edu.cn/i",
        )) { "other=2" }
        assertTrue(seen.map { it.second } == listOf("session=1", "other=2", null, null), seen.toString())
    }
}
