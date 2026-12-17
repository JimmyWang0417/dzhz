package com.xjtu.toolbox.library

import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

/** 查单个座位空不空：就是桌面二维码本身打开的那个 `/qavail/` 页面，一次请求，比拉整层座位表（`qspace` + `qseat`）快得多，扫码弹确认时用。 */
object LibrarySeatAvailability {
    /** `/qavail/` 页面标题「西安交通大学图书馆图书预约系统」，座位不存在时也有。 */
    private const val PAGE_MARK = "图书馆图书预约系统"
    private val STATUS_RE = Regex("""座位号：\S+\s+预约状态:\s*(\S+)""")

    fun fetch(client: OkHttpClient, qr: LibrarySeatQr): LibrarySeatStatus {
        val url = "${LibraryPages.BASE_URL}/qavail/?seat=${qr.seat}&sp=${qr.areaCode}"
        val html = client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) throw java.io.IOException("座位状态查询失败：HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        if (PAGE_MARK !in html) throw java.io.IOException("不是图书馆预约系统的页面")
        return parse(html)
    }

    /** 页面是 `<h4>座位号：X</h4>…<h4>预约状态:</h4><h3>状态<h3>`（h3 没闭合），脚本里也有「空闲」字样，先去掉脚本。 */
    internal fun parse(html: String): LibrarySeatStatus {
        if ("座位号" !in html) return LibrarySeatStatus.NotFound
        val doc = Jsoup.parse(html)
        doc.select("script, style").remove()
        val text = doc.body()?.text().orEmpty().replace('\u00A0', ' ')
        val m = STATUS_RE.find(text) ?: return LibrarySeatStatus.NotFound
        return LibrarySeatStatus.Known(m.groupValues[1])
    }
}
