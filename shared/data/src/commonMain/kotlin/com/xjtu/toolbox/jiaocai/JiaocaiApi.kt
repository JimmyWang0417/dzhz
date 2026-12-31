package com.xjtu.toolbox.jiaocai

import com.xjtu.toolbox.auth.textbookReader
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.TextbookRequest
import com.xjtu.toolbox.auth.textbookPage
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.encodeUrlComponent
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.jsonObject

class JiaocaiApi internal constructor(private val request: TextbookRequest) {
    constructor(site: SiteChannel) : this(textbookReader(site))

    private val BASE get() = JiaocaiLogin.BASE
    private val FID get() = "17071"
    private val PAGE_ID get() = "13858"
    private val SEARCH_ID get() = "10700"

    private suspend fun get(url: String) = textbookPage(request, url, mapOf(
        "Referer" to "$BASE/",
        "X-Requested-With" to "XMLHttpRequest",
    ))

    /** 搜索教材，返回书目列表 */
    suspend fun search(keyword: String, page: Int = 1, pageSize: Int = 20): List<JiaocaiBook> {
        // 断网、登录失效、返回的不是 JSON 都往外抛：界面要能分清「没搜到」和「没搜成」（#1009）。
        // 协程取消也一并原样抛出
        return run {
            val url = "$BASE/engine2/search/search-list" +
                    "?wfwfid=$FID" +
                    "&keyWord=${encodeUrlComponent(keyword)}" +
                    "&pageIndex=$page" +
                    "&pageSize=$pageSize" +
                    "&pageId=$PAGE_ID" +
                    "&searchStrategy=0" +
                    "&searchId=$SEARCH_ID"
            val body = get(url)
            val json = body.safeParseJsonObject()
            val list = json.obj("data")?.arr("dataList") ?: return emptyList()
            list.mapNotNull { elem ->
                try {
                    val obj = elem.jsonObject
                    val raw = obj.get("content")?.safeString() ?: ""
                    JiaocaiBook(
                        id = obj.get("id")?.safeString() ?: return@mapNotNull null,
                        appId = obj.get("appId")?.safeInt() ?: 0,
                        engineInstanceId = obj.get("engineInstanceId")?.safeInt() ?: 0,
                        title = (obj.get("title")?.safeString() ?: "").replace(TAG_RE, ""),
                        author = obj.get("author")?.safeString() ?: "",
                        summary = plainText(raw),
                        ssno = SSNO_RE.find(raw)?.groupValues?.get(1),
                        fields = parseFields(raw),
                    )
                } catch (e: Exception) { null }
            }
        }
    }

    /**
     * 取一本教材的 ssno。
     *
     * search-list 返回的 `content` 已经被服务端剥掉了 `<a>`，只剩"获取方式一：本地全文"
     * 这段文字，链接和 ssno 都不在里面；详情接口才带完整富文本。所以进详情页时补一次。
     */
    suspend fun fetchSsno(book: JiaocaiBook): String? {
        val numericId = book.id.substringAfterLast('_').takeIf { value -> value.isNotEmpty() && value.all { it in '0'..'9' } } ?: return null
        return try {
            val html = get(
                "$BASE/engine2/d/$numericId/${book.engineInstanceId}/0/${book.appId}" +
                    "?pageId=$PAGE_ID&engineInstanceId=${book.engineInstanceId}"
            )
            SSNO_RE.find(html)?.groupValues?.get(1)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        /**
         * 「本地全文」链接形如
         * `http://jiaocai1.lib.xjtu.edu.cn:9088/guajie/common?ssno=15065267&cpage=1&channel=100`。
         * 端口和路径都可能变（443 上另有 /front/reader/goRead），只锚定域名和 ssno。
         */
        private val SSNO_RE = Regex("""jiaocai1\.lib\.xjtu\.edu\.cn[^"'<>\s]*?[?&]ssno=(\d+)""")

        private val TAG_RE = Regex("""<[^>]+>""")

        /** content 是 `<br>` 分行的富文本，去标签前先留住换行 */
        private fun plainText(html: String): String =
            html.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
                .replace(TAG_RE, "")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .lines().map(String::trim).filter { it.isNotBlank() }
                .joinToString("\n")

        /**
         * 把 `键：值` 拆成 map。分隔符有两层：`<br>` 换行，以及
         * "教材名称：…；编者：…；出版社：…" 这种一行内的全角分号。取不出键的片段丢弃。
         */
        private fun parseFields(html: String): Map<String, String> =
            plainText(html).split('\n', '；', ';').mapNotNull { seg ->
                val part = seg.trim()
                val idx = part.indexOf('：').takeIf { it > 0 } ?: return@mapNotNull null
                part.substring(0, idx).trim() to part.substring(idx + 1).trim()
            }.filter { it.second.isNotBlank() }.toMap()
    }
}
