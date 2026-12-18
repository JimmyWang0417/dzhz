package com.xjtu.toolbox.notification

import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.html.dom.HtmlElement
import com.xjtu.toolbox.html.dom.HtmlText
import com.xjtu.toolbox.util.collapseWhitespace
import com.xjtu.toolbox.util.encodeUrlComponent
import com.xjtu.toolbox.util.todayOnCampus
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.*
import kotlin.io.encoding.Base64

private fun HtmlElement.links() = elements().filter { it.tag == "a" && it.hasAttr("href") }
private fun HtmlElement.ownText() = childNodes().filterIsInstance<HtmlText>().joinToString("") { it.text() }.collapseWhitespace()
private fun HtmlElement.parents() = generateSequence(parent) { it.parent }

private fun resolveUrl(base: String, href: String): String? {
    val text = href.trim()
    if (text.isEmpty() || text.startsWith('#') || text.any { it.isISOControl() || it == '\\' }) return null
    return runCatching {
        URLBuilder(base).apply {
            parameters.clear()
            fragment = ""
        }.takeFrom(text).build().takeIf {
            it.protocol in listOf(URLProtocol.HTTP, URLProtocol.HTTPS) && it.user == null && it.password == null
        }?.toString()
    }.getOrNull()
}

/** Recognize the original list templates with the portable DOM, without a CSS engine. */
private class NoticeListSelector(selector: String) {
    private val line = selector == "li[id^=line_u]"
    private val list = selector.removeSuffix(" > li").substringAfterLast(' ')
    private val container = selector.removeSuffix(" > li").substringBeforeLast(' ', "").removeSuffix(" >")
    private val direct = " > ul" in selector

    private fun HtmlElement.matchesPart(part: String): Boolean = when {
        part.startsWith('#') -> attr("id") == part.drop(1)
        '.' in part -> (part.startsWith('.') || tag == part.substringBefore('.')) && hasClass(part.substringAfter('.'))
        else -> tag == part
    }

    fun matches(li: HtmlElement): Boolean {
        if (line) return li.attr("id").startsWith("line_u")
        val ul = li.parent ?: return false
        return ul.matchesPart(list) && (container.isEmpty() ||
            if (direct) ul.parent?.matchesPart(container) == true else ul.parents().any { it.matchesPart(container) })
    }
}

/** A cursor belongs to one campus site. All HTTP operations are supplied by the platform client. */
internal class CampusNoticeSite(private val source: NotificationSource) {
    internal data class Cursor(val page: Int, val next: String?, val first: String)
    private val cursor = MutableStateFlow<Cursor?>(null)
    private val action = MutableStateFlow<String?>(null)
    private val origin = "https://" + Url(source.baseUrl).host

    companion object {
        private val LIST_SELECTORS = listOf(
            // 常见 XJTU 模板
            "div.list_rnr > ul > li",
            "div.list_rlb > ul > li",       // XSC / CLET / MARX 模板
            "#ny-main ul.list > li",
            "div.list_right_con > ul > li",
            "main ul.news_list > li",
            "ul.news_list > li",
            ".main_conRCR ul > li",
            "div.list_con > ul > li",
            ".news-list ul > li",
            "div.content ul.list > li",
            "div.article-list ul > li",
            "ul.clearfix > li",
            "ul.wp_article_list > li",
            "div.right-list ul > li",
            ".list_box ul > li",
            "div.tzgg > ul > li",           // SOM / SAE 模板
            "ul.txtList > li",              // MEC 模板
            "div.nyrCon ul > li",           // MEC 备选
            // WisdPower CMS / 博达 / ZZNode 系列
            "div.list ul > li",
            "div.list > ul > li",
            ".news_list ul > li",
            "div.newslist ul > li",
            "div.right_con ul > li",
            "#container ul > li",
            "div.content_area ul > li",
            "div.list_main > ul > li",
            "ul.listg > li",                 // PEC 实践教学中心
            "div.tzgg_lr ul > li",           // 电信学部首页通知条
            "li[id^=line_u]",                // 仲英书院 VSB 静态翻页列表

        ).map(::NoticeListSelector)

        /** 主 URL 不可用时，尝试的备选路径（覆盖 XJTU 各学院 CMS 常见变体） */
        val FALLBACK_PATHS = listOf(
            // 标准路径
            "/xwgg/tzgg.htm",
            "/xwgg/tzgg1.htm",
            // 首页下级路径
            "/index/tzgg.htm",
            "/index/tzgg1.htm",
            "/index/tzgg/bks.htm",
            "/index/jxjw1.htm",
            // 新闻/通知类路径
            "/xwzx/tzgg.htm",
            "/xwxx/tzgg.htm",
            "/xwxx/bksjw.htm",
            "/xwgg1/tzgg.htm",
            "/dzxxxb/tzgg.htm",
            // 教学事务类路径
            "/jzxx/bks.htm",
            "/glfw/jxjw.htm",
            "/rcpy/bks/jxtz1.htm",
            // 公告/学工类路径
            "/ggl/tzgg.htm",
            "/xgdt/tzgg.htm",
            "/xydt/tzgg.htm",
            "/xxgg/tzgg.htm",
            "/glfw/tzgg.htm",
            // 传统路径
            "/tzgg.htm",
            "/xyxw/tzgg.htm",
            "/xwgg/xytz.htm",
            "/xytz.htm",
            "/xwgg.htm",
            "/notice.htm",
            "/jxxx/jxtz2.htm",
        )

        // ── 预编译正则（避免每次调用重新编译） ──
        private val FULL_DATE_RE = Regex("""\d{4}[-./]\d{1,2}[-./]\d{1,2}""")
        private val YEAR_MONTH_RE = Regex("""(\d{4})[-./](\d{1,2})""")
        private val MONTH_DAY_RE = Regex("""(\d{1,2})[-./](\d{1,2})""")
        private val YEAR_ONLY_RE = Regex("""\b(\d{4})\b""")
        private val SMALL_NUM_RE = Regex("""\b(\d{1,2})\b""")
        private val DIGITS_RE = Regex("""\d+""")
        /** CMS 详情、相对路径 info/栏/文.htm，以及书院站点外链的微信稿。 */
        private val ARTICLE_HREF_RE = Regex(
            """(?:^|/)info/\d+/|content\.jsp|mp\.weixin\.qq\.com/s/""",
            RegexOption.IGNORE_CASE,
        )
    }

    private inline fun document(url: String, fetch: (String) -> String): HtmlElement? {
        if (!url.startsWith("$origin/")) return null
        return try {
            HtmlDom.parseBody(fetch(url)).takeIf { it.text().length >= 50 }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    inline fun page(page: Int, unavailable: () -> Boolean, fetch: (String) -> String): NotificationPage {
        val empty = NotificationPage(emptyList(), false)
        val failed = empty.copy(failed = true)
        if (page < 1) return empty
        if (unavailable()) return failed
        val saved = if (page == 1) null else cursor.value
        if (saved != null && page == saved.page + 1) {
            val url = saved.next ?: return empty
            return finishPage(document(url, fetch) ?: return failed, url, page, saved.first)
        }
        var url = saved?.first ?: source.baseUrl
        var doc = document(url, fetch)
        if (page == 1 && (doc == null || extractItems(doc).isEmpty())) {
            for (path in FALLBACK_PATHS) {
                if (unavailable()) return failed
                val candidate = origin + path
                if (candidate == source.baseUrl) continue
                val other = document(candidate, fetch) ?: continue
                if (extractItems(other).isNotEmpty()) {
                    url = candidate
                    doc = other
                    break
                }
            }
        }
        val first = url
        var current = doc ?: return failed
        for (n in 2..page) {
            url = findNextAbsUrl(current, url) ?: return empty
            current = document(url, fetch) ?: return failed
        }
        return finishPage(current, url, page, first)
    }

    private fun finishPage(doc: HtmlElement, url: String, page: Int, first: String): NotificationPage {
        val items = extractItems(doc).ifEmpty {
            if (page == 1) doc.elements().filter { it.tag == "ul" || it.tag == "ol" }
                .map { list -> list.children().filter { it.tag == "li" && hasInfoLink(it) } }
                .filter { it.size >= 3 }.maxByOrNull { it.size }.orEmpty() else emptyList()
        }
        val notices = items.mapNotNull { parseListItem(it, url) }.distinctBy { Triple(it.title, it.link, it.source) }
        val next = findNextAbsUrl(doc, url)
        cursor.value = Cursor(page, next, first)
        return NotificationPage(notices, next != null)
    }

    private fun findNextAbsUrl(doc: HtmlElement, url: String): String? {
        val links = doc.links().toList()
        val next = links.firstOrNull { a -> a.parents().any { it.tag == "span" && it.hasClass("p_next") } }
            ?: links.filter { it.ownText().ifBlank { it.text() }.trim() in listOf("下页", "下一页") }
                .let { rows -> rows.firstOrNull { it.hasClass("next") } ?: rows.firstOrNull() }
            ?: return null
        return resolveUrl(url, next.attr("href"))?.takeIf { it != url && it.startsWith("$origin/") }
    }

    private fun hasInfoLink(el: HtmlElement) =
        el.links().firstOrNull()?.let { ARTICLE_HREF_RE.containsMatchIn(it.attr("href")) } == true

    private fun extractItems(doc: HtmlElement): List<HtmlElement> {
        val rows = doc.elements().filter { it.tag == "li" }.toList()
        val lists = LIST_SELECTORS.map { selector -> rows.filter(selector::matches) }.filter { it.size >= 3 }
        val best = lists.map { it.filter(::hasInfoLink) }.filter { it.size >= 3 }.maxByOrNull { it.size }
        return best ?: lists.firstOrNull { items ->
            val dated = items.count { FULL_DATE_RE.containsMatchIn(it.text()) }
            dated >= 3 && dated * 2 >= items.size
        }.orEmpty()
    }

    private fun parseSplitDate(text: String): LocalDate? {
        if (text.isEmpty()) return null

        // 完整日期
        FULL_DATE_RE.find(text)?.let {
            val d = parseDateSafe(it.value); if (d != todayOnCampus()) return d
        }

        // YYYY-MM + DD（SOM/MEC/XSC 模式）
        val ymMatch = YEAR_MONTH_RE.find(text)
        if (ymMatch != null) {
            val y = ymMatch.groupValues[1].toIntOrNull() ?: return null
            val m = ymMatch.groupValues[2].toIntOrNull() ?: return null
            val rest = text.removeRange(ymMatch.range).trim()
            val d = SMALL_NUM_RE.find(rest)?.groupValues?.get(1)?.toIntOrNull()
            if (d != null && y in 2000..2099 && m in 1..12 && d in 1..31)
                return try { LocalDate(y, m, d) } catch (_: Exception) { null }
        }

        // MM/DD + YYYY（CLET 模式）；只有 MM-DD 时按「不会是未来日期」回推年份
        val mdMatch = MONTH_DAY_RE.find(text)
        if (mdMatch != null && ymMatch == null) {
            val a = mdMatch.groupValues[1].toIntOrNull() ?: return null
            val b = mdMatch.groupValues[2].toIntOrNull() ?: return null
            val rest = text.removeRange(mdMatch.range).trim()
            val yStr = YEAR_ONLY_RE.find(rest)?.groupValues?.get(1)
            val y = yStr?.toIntOrNull()
            if (y != null && y in 2000..2099 && a in 1..12 && b in 1..31)
                return try { LocalDate(y, a, b) } catch (_: Exception) { null }
            if (y == null && a in 1..12 && b in 1..31) return inferMonthDay(a, b)
        }

        // YYYY + MM-DD（SAE 模式）
        val yOnly = YEAR_ONLY_RE.find(text)
        if (yOnly != null && ymMatch == null && mdMatch == null) {
            val y = yOnly.groupValues[1].toIntOrNull() ?: return null
            val mdAfter = MONTH_DAY_RE.find(text.removeRange(yOnly.range).trim())
            if (mdAfter != null) {
                val m = mdAfter.groupValues[1].toIntOrNull() ?: return null
                val d = mdAfter.groupValues[2].toIntOrNull() ?: return null
                if (y in 2000..2099 && m in 1..12 && d in 1..31)
                    return try { LocalDate(y, m, d) } catch (_: Exception) { null }
            }
        }

        return null
    }

    /** 页面只给 MM-DD 时，把「比今天晚一周以上」的日期算到去年。 */
    private fun inferMonthDay(month: Int, day: Int): LocalDate? {
        return try {
            val today = todayOnCampus()
            val candidate = LocalDate(today.year, month, day)
            if (candidate > today.plus(7, DateTimeUnit.DAY)) candidate.minus(1, DateTimeUnit.YEAR) else candidate
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Jsoup .text() 不在内联子元素间插空格，导致 <b>24</b><i>2025/12</i> 变 "242025/12"
     * 本函数把所有子节点（Element + TextNode）用空格拼接，保证数字片段可分离
     */
    private fun textWithSpaces(el: HtmlElement): String {
        if (el.childNodes().size <= 1) return el.text()
        return el.childNodes().joinToString(" ") { node ->
            when (node) {
                is HtmlText -> node.text().trim()
                is HtmlElement -> node.text()
            }
        }.collapseWhitespace()
    }

    private fun extractDateFromLi(el: HtmlElement): LocalDate {
        // ── 1. 特定 CSS 选择器（含完整日期的元素） ──
        for (sel in listOf("span.time", "span.date", "em")) {
            val t = el.elements().firstOrNull { it.tag == sel.substringBefore('.') &&
                ('.' !in sel || it.hasClass(sel.substringAfter('.'))) }?.text() ?: continue
            if (FULL_DATE_RE.containsMatchIn(t)) return parseDateSafe(t)
        }

        // ── 2. 任意 span：先找完整日期，再尝试拆分拼接 ──
        for (span in el.elements().filter { it.tag == "span" }) {
            val t = textWithSpaces(span)
            if (FULL_DATE_RE.containsMatchIn(t)) return parseDateSafe(t)
            // 仅含 ≥3 个数字片段时尝试拆分（CLET/XSC 模板）
            if (DIGITS_RE.findAll(t).count() >= 3) {
                parseSplitDate(t)?.let { return it }
            }
        }

        // ── 3. 日期容器拆分拼接（class 含 date/time 或 <time> 标签） ──
        for (container in el.elements().filter { it.tag == "time" || "date" in it.attr("class") || "time" in it.attr("class") }) {
            parseSplitDate(textWithSpaces(container))?.let { return it }
        }

        // ── 4. 兜底：li 全文正则 ──
        FULL_DATE_RE.find(el.text())?.let { return parseDateSafe(it.value) }
        return todayOnCampus()
    }

    private fun parseListItem(el: HtmlElement, baseUrl: String): Notification? {
        val aTag = el.links().firstOrNull() ?: return null
        val href = aTag.attr("href")
        if (href.isBlank() || href == "#" || href.startsWith("javascript")) return null

        val title = aTag.attr("title").ifBlank {
            aTag.elements().firstOrNull { it.tag == "p" && it.parent?.children()?.getOrNull(1) === it }?.text()
                ?: aTag.selectFirst("p")?.text()
                ?: aTag.ownText().ifBlank { aTag.text() }
        }.trim()
        if (title.isBlank() || title.length < 4) return null

        val link = resolveUrl(baseUrl, href) ?: return null
        val date = extractDateFromLi(el)

        val tagText = aTag.selectFirst("i")?.text()?.trim('[', ']', '【', '】') ?: ""
        val tags = if (tagText.isNotEmpty()) listOf(tagText) else emptyList()

        return Notification(title = title, link = link, source = source, date = date, tags = tags)
    }
    inline fun search(keyword: String, pages: Int, unavailable: () -> Boolean, fetch: (String) -> String): List<Notification> {
        val kw = keyword.trim()
        if (kw.isEmpty()) return emptyList()
        if (action.value == null) {
            try {
                action.value = VsbSearch.action(fetch("$origin/")).orEmpty()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Do not cache a network failure as a site without a search form.
            }
        }
        var route = action.value?.takeIf { it.isNotEmpty() }
        val found = linkedMapOf<String, Notification>()
        for (n in 1..pages.coerceAtLeast(1)) {
            val vsb = route?.let {
                val url = VsbSearch.url(origin, it, kw, n)
                VsbSearch.parse(fetch(url), url, source, n)
            }
            if (n == 1 && vsb != null && vsb.page.items.isEmpty() && vsb.undatedHits > 0) route = null
            val result = if (route != null && vsb != null) vsb.page else {
                val list = page(n, unavailable, fetch)
                check(!list.failed) { "通知列表暂不可用" }
                list.copy(items = NoticeResults.filterTitles(list.items, kw))
            }
            result.items.forEach { found.getOrPut(it.link) { it } }
            if (!result.hasMore) break
        }
        return found.values.sortedByDescending { it.date }
    }
}

internal object VsbSearch {
    private val actionPath = Regex("""[a-zA-Z0-9_]+\.jsp\?wbtreeid=\d+""")
    private val DATE_RE = Regex("""(20\d{2})[-/.年](\d{1,2})[-/.月](\d{1,2})""")
    private val CATEGORY_RE = Regex("""^\s*[\[【]([^\]】]{1,12})[\]】]\s*""")

    fun action(html: String): String? = HtmlDom.parseDocument(html).elements()
        .filter { it.tag == "form" }
        .firstNotNullOfOrNull { form ->
            form.attr("action").removePrefix("/").takeIf { path ->
                actionPath.matches(path) && form.elements().any { it.attr("name") == "lucenenewssearchkey" }
            }
        }

    fun url(origin: String, action: String, keyword: String, page: Int): String {
        require(actionPath.matches(action))
        val key = Base64.Default.encode(keyword.encodeToByteArray())
        return "$origin/$action&searchScope=0&currentnum=$page&newskeycode2=${encodeUrlComponent(key)}"
    }

    class VsbResult(val page: NotificationPage, val undatedHits: Int)

    fun parse(html: String, base: String, source: NotificationSource, page: Int): VsbResult {
        val doc = HtmlDom.parseBody(html)
        val latest = todayOnCampus().plus(7, DateTimeUnit.DAY)
        var undated = 0
        val items = doc.links()
            .filter { a -> a.attr("href").contains("info/") }
            .mapNotNull { a ->
                val raw = a.text().replace('​', ' ').trim()
                val category = CATEGORY_RE.find(raw)?.groupValues?.get(1)
                val title = raw.replace(CATEGORY_RE, "").trim()
                if (title.length < 4) return@mapNotNull null
                val link = resolveUrl(base, a.attr("href")) ?: return@mapNotNull null
                // 日期在同一行里，但不一定和链接同层（标题常再包一层 div）：沿父节点逐层找，
                // 碰到装着多条通知的容器就停，免得拿到别条的日期；不看标题本身，标题里常带日期。
                val ownText = a.text()
                val match = a.parents().asSequence()
                    .takeWhile { it.links().filter { link -> "info/" in link.attr("href") }.take(2).count() <= 1 }
                    .firstNotNullOfOrNull { DATE_RE.find(it.text().replace(ownText, "")) }
                // 没年份就没法和别的站一起按时间排，猜年份会把老通知显示成今年：不收，记一笔
                val date = match?.let { m ->
                    runCatching { LocalDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
                } ?: run { undated++; return@mapNotNull null }
                // 置顶占位会写成 2099-12-31 之类的未来日期，不是真通知
                if (date > latest) return@mapNotNull null
                Notification(
                    title = title,
                    link = link,
                    source = source,
                    date = date,
                    tags = listOfNotNull(category),
                )
            }
            .distinctBy { it.link }
            .toList()
        val hasMore = doc.links().any { "currentnum=${page + 1}" in it.attr("href") }
        return VsbResult(NotificationPage(items, hasMore), undated)
    }

}

private val DATE_YMD_RE = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""")

private fun parseDateSafe(dateStr: String): LocalDate {
    return try {
        val cleaned = dateStr.trim().replace('/', '-').replace('.', '-')
        val match = DATE_YMD_RE.find(cleaned)
        if (match != null) {
            val (y, m, d) = match.destructured
            LocalDate(y.toInt(), m.toInt(), d.toInt())
        } else {
            todayOnCampus()
        }
    } catch (_: Exception) {
        todayOnCampus()
    }
}
