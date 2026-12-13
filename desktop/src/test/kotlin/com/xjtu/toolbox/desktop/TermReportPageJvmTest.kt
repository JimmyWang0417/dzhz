package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.desktop.web.TermReportPage
import com.xjtu.toolbox.termreport.TermReportStore
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 学期总结的桌面载体：HTML 原样放进回环页、脚本按 nonce 放行；成品存取落在数据目录。 */
class TermReportPageJvmTest {

    private fun get(url: String): Pair<Int, HttpURLConnection> {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        return c.responseCode to c
    }

    @Test
    fun `内联脚本带上本次响应的 nonce，CSP 只放行这个 nonce`() {
        val html = "<html><body><script>var a=1;</script><p>总结</p></body></html>"
        TermReportPage(html).use { page ->
            val (status, conn) = get(page.url())
            assertEquals(200, status)
            val body = conn.inputStream.readBytes().toString(Charsets.UTF_8)
            val nonce = Regex("<script nonce=\"([^\"]+)\">").find(body)!!.groupValues[1]
            val csp = conn.getHeaderField("Content-Security-Policy")
            assertTrue("script-src 'nonce-$nonce'" in csp)
            assertTrue("default-src 'none'" in csp)
            assertTrue("<p>总结</p>" in body)
        }
    }

    @Test
    fun `总结按账号存成 HTML，往期按新到旧列出`() {
        val dir = Files.createTempDirectory("term-reports").toFile()
        val env = object : com.xjtu.toolbox.termreport.TermReportEnv by unsupportedEnv() {
            override fun reportsDir(account: String?) = dir
        }
        TermReportStore.save(env, "2025-2026-1", "<html>1</html>")
        TermReportStore.save(env, "2025-2026-2", "<html>2</html>")
        assertEquals(listOf("2025-2026-2", "2025-2026-1"), TermReportStore.codes(env))
        assertEquals("<html>1</html>", TermReportStore.load(env, "2025-2026-1"))
    }

    private fun unsupportedEnv(): com.xjtu.toolbox.termreport.TermReportEnv = DesktopTermReportEnv(DesktopAuth())
}
