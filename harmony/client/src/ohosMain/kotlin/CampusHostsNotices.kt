package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.notification.*
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.LocalDate
import kotlinx.io.readByteArray

// School news sites use the same VSB list format. Only follow numbered pagination
// and /info/ links under the source's original HTTPS origin.
private val infoLink = Regex("""<a\b[^>]*href\s*=\s*["']([^"']*info/\d+/\d+\.htm)["'][^>]*>([\s\S]*?)</a>""", RegexOption.IGNORE_CASE)
private val articleDate = Regex("""(20\d{2})[年./-](\d{1,2})[月./-](\d{1,2})""")
private val followingPage = Regex("""<a\b[^>]*href=["']([a-zA-Z0-9_./-]*\d+\.htm)["'][^>]*>\s*(?:下页|下一页|下一頁|&gt;)\s*</a>""", RegexOption.IGNORE_CASE)
private val category = Regex("""^[【\[]([^】\]]{1,20})[】\]]\s*""")
private val title = Regex("""\btitle=["']([^"']+)["']""")
private val tags = Regex("""<[^>]{1,1024}>""")
private val whitespace = Regex("""\s+""")

private fun String.cleanText() = replace(tags, "").replace("&nbsp;", " ").replace("&quot;", "\"")
    .replace("&amp;", "&").replace(whitespace, " ").trim()

private fun article(row: String, origin: String, source: NotificationSource): Notification? {
    val link = infoLink.find(row) ?: return null
    val href = link.groupValues[1]
    if (href.startsWith("//") || (':' in href && !href.startsWith("$origin/"))) return null
    val address = origin + "/info/" + href.substringAfterLast("info/")
    val text = link.groupValues[2].cleanText()
    val label = category.find(text)?.groupValues?.get(1)
    val heading = (title.find(link.value.substringBefore('>'))?.groupValues?.get(1)?.cleanText() ?: text)
        .replaceFirst(category, "").trim().ifEmpty { return null }
    val published = articleDate.find(row.replace(tags, " ")) ?: return null
    val (y, m, d) = published.destructured
    val date = runCatching { LocalDate(y.toInt(), m.toInt(), d.toInt()) }.getOrNull() ?: return null
    return Notification(heading, address, source, tags = listOfNotNull(label), date = date)
}

private suspend fun requestOa(request: OaNoticeRequest): String =
    campusPublicClient.prepareRequest(request.url) {
        request.headers.forEach { (name, value) -> header(name, value) }
        request.form?.let {
            method = HttpMethod.Post
            setBody(it)
        }
    }.execute { response ->
        check(response.status.value == 200)
        val limit = 8 * 1024 * 1024
        val bytes = response.bodyAsChannel().readRemaining(limit.toLong() + 1).readByteArray()
        check(bytes.isNotEmpty() && bytes.size <= limit)
        bytes.decodeToString()
    }

internal class PhoneNotices : NoticeSource {
    private val connectionLimit = Semaphore(4)
    private val lock = Mutex()
    private val addresses = mutableMapOf<Pair<NotificationSource, Int>, String>()

    private suspend fun loadSite(source: NotificationSource, page: Int): NotificationPage {
        val base = source.baseUrl
        val origin = "https://" + base.removePrefix("https://").substringBefore('/')
        val url = if (page == 1) base else lock.withLock { addresses[source to page] }
            ?: return NotificationPage(emptyList(), false)
        val response = campusPublicClient.get(url)
        check(response.status.isSuccess())
        val body = response.bodyAsText()
        check(body.length < 4_000_000)
        val rows = body.split("</li>", ignoreCase = true)
            .mapNotNull { article(it.substringAfterLast("<li"), origin, source) }
            .distinctBy { it.link }
        val next = followingPage.find(body)?.groupValues?.get(1)?.takeUnless { ".." in it || it.startsWith("//") }
            ?.let { if (it.startsWith('/')) origin + it else url.substringBeforeLast('/') + "/" + it }
            ?.takeUnless { it == url }
        if (next != null) lock.withLock { addresses[source to page + 1] = next }
        return NotificationPage(rows, next != null, failed = rows.isEmpty())
    }

    private suspend fun fetch(source: NotificationSource, page: Int, keyword: String?): NotificationPage =
        connectionLimit.withPermit {
            try {
                if (source == NotificationSource.OA) {
                    if (keyword == null) OaNotices.page(page) { requestOa(it) }
                    else OaNotices.search(keyword) { requestOa(it) }
                } else {
                    val list = loadSite(source, page)
                    if (keyword == null) list
                    else list.copy(items = list.items.filter { it.title.contains(keyword, ignoreCase = true) })
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                NotificationPage(emptyList(), false, failed = true)
            }
        }

    override suspend fun page(source: NotificationSource, page: Int) = fetch(source, page, null)

    private suspend fun collect(sources: List<NotificationSource>, page: Int, keyword: String?) = coroutineScope {
        val parts = sources.distinct().map { site ->
            async(Dispatchers.Default) {
                val first = fetch(site, page, keyword)
                val result = if (site != NotificationSource.OA && keyword != null && first.hasMore) {
                    val second = fetch(site, page + 1, keyword)
                    first.copy(items = first.items + second.items, hasMore = false)
                } else first
                site to result
            }
        }.awaitAll()
        MergedNotificationPage(
            items = parts.flatMap { it.second.items }.distinctBy { it.link }.sortedByDescending { it.date },
            skipped = parts.filter { it.second.failed }.map { it.first }.toSet(),
            hasMore = parts.any { it.second.hasMore },
        )
    }

    override suspend fun merged(sources: List<NotificationSource>, page: Int) = collect(sources, page, null)
    override suspend fun search(sources: List<NotificationSource>, keyword: String) = collect(sources, 1, keyword.trim())
}
