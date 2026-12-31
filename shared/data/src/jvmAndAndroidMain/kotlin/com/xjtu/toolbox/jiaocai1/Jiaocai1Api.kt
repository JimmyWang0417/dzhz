package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeQuery
import com.xjtu.toolbox.auth.TextbookRequest
import okhttp3.FormBody
import okhttp3.Request
import java.nio.charset.Charset

class Jiaocai1Api(site: SiteSession) {
    private val core = Jiaocai1ApiCore(TextbookRequest { url, headers, form ->
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
            if (form != null) post(FormBody.Builder(Charsets.UTF_8).apply {
                form.forEach { (name, value) -> add(name, value) }
            }.build())
        }.build()
        site.executeQuery(request).use { it.body?.bytes()?.decodeSmart().orEmpty() }
    }, legacyReaderBase = Jiaocai1ApiCore.LEGACY_BASE, session = site)

    suspend fun classifyTree(): List<Jiaocai1Category> = core.classifyTree()

    suspend fun search(
        keyword: String = "",
        field: Jiaocai1SearchField = Jiaocai1SearchField.BOOK_NAME,
        cls: String = "",
        page: Int = 1,
        orderField: Int = 0,
    ): Jiaocai1SearchResult = core.search(keyword, field, cls, page, orderField)

    suspend fun openBook(ssno: String): Jiaocai1BookHandle? = core.openBook(ssno)

    companion object {
        const val BASE = Jiaocai1ApiCore.BASE
        const val CHANNEL = Jiaocai1ApiCore.CHANNEL
        fun pageUrl(handle: Jiaocai1BookHandle, page: Jiaocai1Page): String = Jiaocai1ApiCore.pageUrl(handle, page)

        /**
         * 站点原始响应是 GBK，但 WebVPN 网关代理时会转码成 UTF-8，所以经代理拿到的是
         * UTF-8；校内直连时才是 GBK。先按 UTF-8 宽松解，出现替换字符 U+FFFD 说明字节
         * 不是 UTF-8，再按 GB18030 解一遍。
         */
        fun ByteArray.decodeSmart(): String {
            val utf8 = String(this, Charsets.UTF_8)
            return if (utf8.contains('�')) String(this, GBK) else utf8
        }

        private val GBK: Charset = Charset.forName("GB18030")
    }
}
