package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.NotificationPage
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.util.encodeUrlComponent
import kotlinx.datetime.LocalDate

// The upstream JVM crawler uses Jsoup. Keep the same URL, tags, dates and page semantics
// on Native, and only ever take the ID from the inline handler, never an arbitrary URL.
private val detailId = Regex("""gotodetail\('([^']{1,100})'\)""")
private val titleAttr = Regex("""\btitle="([^"]+)"""")
private val markup = Regex("""<[^>]{1,1024}>""")
private val datePattern = Regex("""[（(](\d{4})-(\d{1,2})-(\d{1,2})[）)]""")
private val pagination = Regex("""页次[:：]\s*(\d+)\s*/\s*(\d+)\s*页""")

private fun String.visibleText() = replace(markup, "").replace("&nbsp;", " ").replace('\u00a0', ' ')
    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
    .replace("&#39;", "'").replace("&amp;", "&").trim()

internal fun parseOaPage(html: String, page: Int, searching: Boolean = false): NotificationPage {
    val items = html.split("</tr>", ignoreCase = true).mapNotNull { row ->
        if ("noa_list" !in row) return@mapNotNull null
        val id = detailId.find(row)?.groupValues?.get(1) ?: return@mapNotNull null
        val anchor = row.substringAfter("noa_list").substringBefore("</a>")
        val title = (titleAttr.find(anchor)?.groupValues?.get(1) ?: anchor.substringAfter('>')).visibleText()
        val metadata = row.substringAfter("timedate1", "").substringAfter('>', "").substringBefore("</td>").visibleText()
        val date = datePattern.find(metadata) ?: return@mapNotNull null
        val (year, month, day) = date.destructured
        val published = runCatching { LocalDate(year.toInt(), month.toInt(), day.toInt()) }.getOrNull() ?: return@mapNotNull null
        val dept = metadata.take(date.range.first).trim()
        if (title.isBlank()) return@mapNotNull null
        Notification(title, "https://oa.xjtu.edu.cn/zxgg_infonew.jsp?processInsId=" + encodeUrlComponent(id),
            NotificationSource.OA, tags = listOf(dept).filter { it.isNotEmpty() }, date = published)
    }.distinctBy { it.link }
    val pages = pagination.find(html.visibleText())?.groupValues
    // A successful zero-result search reports page 0/0. Other empty pages can be
    // an upstream error or a changed layout and must remain retryable.
    if (searching && page == 1 && items.isEmpty() && pages?.get(1) == "0" && pages[2] == "0") {
        return NotificationPage(emptyList(), hasMore = false)
    }
    if (items.isEmpty() || (pages != null && pages[1].toIntOrNull() != page)) {
        return NotificationPage(emptyList(), hasMore = false, failed = true)
    }
    return NotificationPage(items, pages?.get(2)?.toIntOrNull()?.let { page < it } ?: (items.size >= 25))
}
