// l10n-ignore-file
package com.xjtu.toolbox.notification

import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.html.dom.HtmlElement
import com.xjtu.toolbox.util.encodeUrlComponent
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDate

internal const val NOTICE_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

internal class OaNoticeRequest(
    val url: String,
    val headers: Map<String, String>,
    val form: String? = null,
)

/** OA 公告协议与 HTML 解析。内联传输回调兼容阻塞的 JVM API 和挂起的 Native API。 */
internal object OaNotices {
    private val indexUrl = NotificationSource.OA.baseUrl
    private val detailUrl = indexUrl.substringBeforeLast('/') + "/zxgg_infonew.jsp"
    private val listHeaders = mapOf("User-Agent" to NOTICE_USER_AGENT)
    private val searchHeaders = listHeaders + mapOf(
        "Referer" to indexUrl,
        "Content-Type" to "application/x-www-form-urlencoded",
    )
    private const val PAGE_SIZE = 25
    private val detailId = Regex("""gotodetail\('([^']+)'\)""")
    private val metadata = Regex("""^(.*?)[（(](\d{4})-(\d{1,2})-(\d{1,2})[）)]""")
    private val pagination = Regex("""页次[:：]\s*(\d+)\s*/\s*(\d+)\s*页""")
    private val failedPage = NotificationPage(emptyList(), hasMore = false, failed = true)

    inline fun page(page: Int, fetch: (OaNoticeRequest) -> String): NotificationPage {
        val pageNo = page.coerceAtLeast(1)
        val url = if (pageNo == 1) indexUrl else "$indexUrl?strPageNo=$pageNo"
        return parsePage(fetch(OaNoticeRequest(url, listHeaders)), pageNo)
    }

    inline fun search(keyword: String, pages: Int = 2, fetch: (OaNoticeRequest) -> String): NotificationPage {
        val query = keyword.trim()
        if (query.isEmpty()) return NotificationPage(emptyList(), hasMore = false)

        val firstPageForm = "_ggzt=" + encodeUrlComponent(query) + "&_fromdeptname="
        val notices = linkedMapOf<String, Notification>()
        for (page in 1..pages.coerceAtLeast(1)) {
            val form = if (page == 1) firstPageForm else "$firstPageForm&strPageNo=$page"
            val result = laterPageOrNull(page) {
                parsePage(fetch(OaNoticeRequest(indexUrl, searchHeaders, form)), page, searching = true)
            } ?: break
            if (result.failed && page == 1) return result
            if (result.failed) break
            result.items.forEach { notices.getOrPut(it.link) { it } }
            if (!result.hasMore) break
        }
        return NotificationPage(notices.values.sortedByDescending { it.date }, hasMore = false)
    }

    fun parsePage(html: String, page: Int, searching: Boolean = false): NotificationPage {
        val body = HtmlDom.parseBody(html)
        val items = body.elements()
            .filter { it.tag == "a" && it.hasClass("noa_list") }
            .mapNotNull(::parseNotice)
            .distinctBy { it.link }
            .toList()
            .settleUndated()

        val pages = pagination.find(body.text())
        if (pages == null) {
            return if (items.isEmpty()) failedPage else NotificationPage(items, hasMore = items.size >= PAGE_SIZE)
        }
        val current = pages.groupValues[1].toIntOrNull() ?: return failedPage
        val total = pages.groupValues[2].toIntOrNull() ?: return failedPage
        if (searching && page == 1 && current == 0 && total == 0 && items.isEmpty()) {
            return NotificationPage(emptyList(), hasMore = false)
        }
        if (items.isEmpty() || current != page || total < current) return failedPage
        return NotificationPage(items, hasMore = current < total)
    }

    private fun parseNotice(anchor: HtmlElement): Notification? {
        val title = anchor.attr("title").ifBlank { anchor.text() }.trim()
        if (title.length < 4) return null
        val id = detailId.find(anchor.attr("onclick"))?.groupValues?.get(1) ?: return null
        // 部门和日期写在同一行的另一格。认不出也留着这条，标成没有日期
        val meta = generateSequence(anchor.parent) { it.parent }.firstOrNull { it.tag == "tr" }
            ?.elements()?.firstOrNull { it.tag == "td" && it.hasClass("timedate1") }
            ?.let { metadata.find(it.text().replace('\u00a0', ' ').trim()) }?.groupValues
        val date = meta?.let { runCatching { LocalDate(it[2].toInt(), it[3].toInt(), it[4].toInt()) }.getOrNull() }

        return Notification(
            title = title,
            link = "$detailUrl?processInsId=" + encodeUrlComponent(id),
            source = NotificationSource.OA,
            tags = listOfNotNull(meta?.get(1)?.trim()?.ifEmpty { null }),
            date = date ?: todayOnCampus(),
            dated = date != null,
        )
    }
}
