package com.xjtu.toolbox.library

import okhttp3.OkHttpClient
import okhttp3.Request

/** 查单个座位空不空：就是桌面二维码本身打开的那个 `/qavail/` 页面，一次请求，比拉整层座位表（`qspace` + `qseat`）快得多，扫码弹确认时用。 */
object LibrarySeatAvailability {
    fun fetch(client: OkHttpClient, qr: LibrarySeatQr): LibrarySeatStatus {
        val url = LibraryPages.BASE_URL + qr.availabilityPath()
        val html = client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) throw java.io.IOException("座位状态查询失败：HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
        return LibrarySeatPage.checked(html)
    }

    internal fun parse(html: String): LibrarySeatStatus = LibrarySeatPage.parse(html)
}
