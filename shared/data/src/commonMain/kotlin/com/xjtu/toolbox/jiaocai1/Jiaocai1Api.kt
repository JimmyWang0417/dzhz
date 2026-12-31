// l10n-ignore-file
package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.auth.textbookReader
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.TextbookRequest
import com.xjtu.toolbox.auth.textbookPage
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.stringValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject

class Jiaocai1Api internal constructor(
    private val request: TextbookRequest,
    private val legacyReaderBase: String? = null,
    private val session: Any = Any(),
) {
    constructor(site: SiteChannel) : this(textbookReader(site), legacyReaderBase = LEGACY_BASE, session = site)

    private suspend fun get(url: String, referer: String = "$BASE/front/"): String =
        textbookPage(request, url, mapOf("Referer" to referer, "X-Requested-With" to "XMLHttpRequest"))

    // ── 分类树 ───────────────────────────────────────────────────────

    /** 四级中图法分类树，返回顶层节点。取不到就抛，由界面给原因和重试。 */
    suspend fun classifyTree(): List<Jiaocai1Category> {
        val body = get("$BASE/front/classify/info?channeltype=$CHANNEL")
        val arr = body.safeParseJsonObject().arr("classifyList")
            ?: throw IllegalStateException("全文库没返回分类目录")
        val flat = arr.mapNotNull { el ->
            try {
                val o = el.jsonObject
                Jiaocai1Category(
                    id = o.get("classifyid")?.stringValue ?: return@mapNotNull null,
                    name = o.get("classifyname")?.stringValue ?: "",
                    level = o.get("clevel")?.intValue ?: 1,
                    parentId = o.get("pid")?.intValue ?: 0,
                    nodeId = o.get("id")?.intValue ?: 0,
                )
            } catch (_: Exception) {
                null
            }
        }
        return buildTree(flat)
    }

    private fun buildTree(flat: List<Jiaocai1Category>): List<Jiaocai1Category> {
        val byParent = flat.groupBy { it.parentId }
        fun expand(node: Jiaocai1Category): Jiaocai1Category =
            node.copy(children = byParent[node.nodeId].orEmpty().map(::expand))
        return byParent[0].orEmpty().map(::expand)
    }

    // ── 检索 ─────────────────────────────────────────────────────────

    /**
     * [keyword] 留空 + [cls] 非空即为按分类浏览。
     *
     * 请求体按 UTF-8 编码，服务端 URIEncoding 就是 UTF-8。
     */
    suspend fun search(
        keyword: String = "",
        field: Jiaocai1SearchField = Jiaocai1SearchField.BOOK_NAME,
        cls: String = "",
        page: Int = 1,
        orderField: Int = 0,
    ): Jiaocai1SearchResult {
        val form = buildList {
            add("cpage" to page.toString())
            add("stype" to "1")
            add("orderField" to orderField.toString())
            add("sw" to keyword)
            add("searchField" to field.key)
            if (cls.isNotBlank()) add("cls" to cls)
        }
        return parseSearchHtml(textbookPage(request, SEARCH_URL, mapOf(
            "Referer" to "$BASE/front/book/search/page",
            "X-Requested-With" to "XMLHttpRequest",
        ), form))
    }

    private fun parseSearchHtml(html: String): Jiaocai1SearchResult {
        val books = LI_RE.findAll(html).mapNotNull { m ->
            val li = m.groupValues[1]
            val ssno = SSNO_RE.find(li)?.groupValues?.get(1) ?: return@mapNotNull null
            val fields = DD_RE.findAll(li)
                .map { stripTags(it.groupValues[1]) }
                .mapNotNull { text ->
                    val idx = text.indexOf('：').takeIf { it > 0 } ?: return@mapNotNull null
                    text.substring(0, idx).trim() to text.substring(idx + 1).trim()
                }
                .toMap()
            Jiaocai1Book(
                ssno = ssno,
                title = TITLE_RE.find(li)?.groupValues?.get(1)?.let(::unescape)?.trim().orEmpty(),
                author = fields["作者"].orEmpty(),
                publishDate = fields["出版日期"].orEmpty(),
                themeWord = fields["主题词"].orEmpty(),
                callNo = fields["索书号"].orEmpty(),
                classifyPath = fields["分类"].orEmpty(),
                coverUrl = COVER_RE.find(li)?.groupValues?.get(1)?.let(::unescape).orEmpty(),
            )
        }.toList()

        return Jiaocai1SearchResult(
            books = books,
            totalRows = TOTAL_ROW_RE.find(html)?.groupValues?.get(1)?.toIntOrNull() ?: books.size,
            currentPage = CPAGE_RE.find(html)?.groupValues?.get(1)?.toIntOrNull() ?: 1,
            totalPages = SUM_PAGE_RE.find(html)?.groupValues?.get(1)?.toIntOrNull() ?: 1,
        )
    }

    // ── 打开一本书 ───────────────────────────────────────────────────

    /**
     * 用 [ssno] 换阅读句柄。同一本书并发 open 会让先拿到的令牌失效，所以按 ssno 单飞。
     */
    suspend fun openBook(ssno: String): Jiaocai1BookHandle? {
        if (ssno.isEmpty() || ssno.any { it !in '0'..'9' }) return null
        val key = session to ssno
        val (wait, mine) = openMutex.withLock {
            opening[key]?.let { it to false } ?: run {
                val deferred = CompletableDeferred<Jiaocai1BookHandle?>()
                opening[key] = deferred
                deferred to true
            }
        }
        if (!mine) return wait.await()
        return try {
            val result = openBookOnce(ssno)
            wait.complete(result)
            result
        } catch (e: Throwable) {
            wait.completeExceptionally(e)
            throw e
        } finally {
            withContext(NonCancellable) {
                openMutex.withLock { opening.remove(key) }
            }
        }
    }

    private suspend fun openBookOnce(ssno: String): Jiaocai1BookHandle? {
        parseReader(ssno, get("$BASE/front/reader/goRead?ssno=$ssno&channel=$CHANNEL&jpgread=1"))
            ?.let { return it }
        val fallback = legacyReaderBase ?: return null
        return try {
            parseReader(ssno, get("$fallback$LEGACY_PATH?ssno=$ssno&cpage=1&channel=$CHANNEL"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun parseReader(ssno: String, html: String): Jiaocai1BookHandle? {
        if (html.isBlank()) return null
        val jpgPath = JPG_PATH_RE.find(html)?.groupValues?.get(1) ?: return null
        val rangesRaw = PAGES_RE.find(html)?.groupValues?.get(1) ?: return null
        val ranges = PAIR_RE.findAll(rangesRaw)
            .map { IntRange(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }
            .toList()
        if (ranges.size != Jiaocai1Paging.TYPE_COUNT) return null
        return Jiaocai1BookHandle(
            ssno = ssno,
            title = HEAD_TITLE_RE.find(html)?.groupValues?.get(1)?.let(::unescape)?.trim().orEmpty(),
            jpgPath = jpgPath,
            pageRanges = ranges,
            bookPages = BOOK_PAGES_RE.find(html)?.groupValues?.get(1)?.toIntOrNull() ?: 0,
        )
    }

    companion object {
        private val openMutex = Mutex()
        private val opening = mutableMapOf<Pair<Any, String>, CompletableDeferred<Jiaocai1BookHandle?>>()


        const val HOST = "jiaocai1.lib.xjtu.edu.cn"
        const val BASE = "https://$HOST"
        const val SEARCH_PATH = "/front/book/search/index"
        const val SEARCH_URL = "$BASE$SEARCH_PATH"
        const val LEGACY_PATH = "/guajie/common"
        const val LEGACY_BASE = "http://$HOST:9088"

        /** 图书频道 */
        const val CHANNEL = "100"

        /**
         * `zoom=0` 即最高画质。reader.js 注明 dll 侧缩放只改展示尺寸，
         * 拿不到更高分辨率的原图。
         */
        fun pageUrl(handle: Jiaocai1BookHandle, page: Jiaocai1Page): String =
            "$BASE/jpath/${handle.jpgPath}${page.fileName}.jpg?zoom=0"

        // 搜索结果 HTML
        private val LI_RE = Regex("""<li>(.*?)</li>""", RegexOption.DOT_MATCHES_ALL)
        private val SSNO_RE = Regex("""goRead\?ssno=(\d+)""")
        private val TITLE_RE = Regex("""<a[^>]*title="([^"]*)"""")
        private val COVER_RE = Regex("""<img[^>]*\ssrc="([^"]+)"""")
        private val DD_RE = Regex("""<dd>(.*?)</dd>""", RegexOption.DOT_MATCHES_ALL)
        private val CPAGE_RE = Regex("""data-cpage="(\d+)"""")
        private val SUM_PAGE_RE = Regex("""data-sum-page="(\d+)"""")
        private val TOTAL_ROW_RE = Regex("""data-totalrow="(\d+)"""")

        // reader.shtml 内联脚本
        private val JPG_PATH_RE = Regex("""jpgPath:\s*"([^"]+)"""")
        private val PAGES_RE = Regex("""var\s+pages\s*=\s*(\[\[.*?]]);""")
        private val PAIR_RE = Regex("""\[\s*(-?\d+)\s*,\s*(-?\d+)\s*]""")
        private val BOOK_PAGES_RE = Regex("""var\s+bookPages\s*=\s*(\d+)""")
        private val HEAD_TITLE_RE = Regex("""<title>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL)

        private val TAG_RE = Regex("""<[^>]+>""")

        private fun stripTags(s: String): String = unescape(TAG_RE.replace(s, "")).trim()

        private fun unescape(s: String): String = s
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&amp;", "&")

    }
}
