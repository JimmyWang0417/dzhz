// l10n-ignore-file
package com.xjtu.toolbox.notification

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.IO
import kotlinx.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/**
 * 学校各网站的通知，各端共用。这里管并发、限时和合并；页面怎么取在 [NoticePages]，
 * 列表、翻页、站内搜索怎么解析在 [CampusNoticeSite] 和 [OaNotices]。
 */
class NotificationApi internal constructor(private val pages: NoticePages) {
    /** 限时取通知时，超时没回来的抓取留在这里自己跑完（见 [getMergedNotificationsWithSkipped] 的 deadlineMs）。 */
    private val detachedFetches = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val sites = NotificationSource.entries.filter { it != NotificationSource.OA }.associateWith(::CampusNoticeSite)

    /**
     * 对一个学院站的一次取数。整站取不到时不再逐个去试备选路径：
     * 白发上百个请求，中途碰巧放行还会把别的栏目当成这个来源的通知。
     */
    private inner class SiteRead(private val source: NotificationSource) {
        private var blocked = false

        fun unavailable(): Boolean = blocked || pages.unreachable(source)

        suspend fun fetch(url: String): String = try {
            pages.page(url)
        } catch (failure: NoticeSiteBlocked) {
            blocked = true
            throw failure
        }
    }

    // 列表页也挂着站群的人机验证，和学院站一样取
    private suspend fun readOa(request: OaNoticeRequest): String =
        if (request.form == null) pages.page(request.url) else pages.submit(request)

    suspend fun getNotificationPage(source: NotificationSource, page: Int = 1): NotificationPage {
        val failed = NotificationPage(emptyList(), hasMore = false, failed = true)
        if (pages.unreachable(source)) return failed
        val site = sites[source]
        if (site != null) {
            val read = SiteRead(source)
            return site.page(page, { read.unavailable() }) { read.fetch(it) }
        }
        return try {
            OaNotices.page(page) { readOa(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed
        }
    }

    /**
     * 取多个来源的通知，并返回本次没取到的来源集合（连不上、过不了验证、认不出页面）。
     * 客户端应在 UI 上提示「以下来源暂不可用：…」——否则用户以为没通知。
     */
    suspend fun getMergedNotificationsWithSkipped(
        sources: List<NotificationSource>,
        page: Int = 1,
        /**
         * 整批最多等多久（毫秒）；到点还没回来的来源记进 skipped，不再等它。null = 等齐（页面刷新用）。
         * 学院官网偶尔很慢（连接 5 秒 + 读 10 秒才超时），小岱不该为一个站把整轮卡住。
         */
        deadlineMs: Long? = null,
    ): MergedNotificationPage = coroutineScope {
        val results = if (deadlineMs == null) {
            sources.map { source ->
                async(Dispatchers.IO) { source to runCatching { getNotificationPage(source, page) } }
            }.awaitAll()
        } else {
            // 抓取是阻塞的网络请求，取消打不断它；放在不随本次调用等待的作用域里跑，到点直接不等
            val started = TimeSource.Monotonic.markNow()
            val pending = sources.map { source ->
                source to detachedFetches.async { runCatching { getNotificationPage(source, page) } }
            }
            pending.map { (source, job) ->
                val left = deadlineMs - started.elapsedNow().inWholeMilliseconds
                val result = if (left <= 0 && !job.isCompleted) null
                    else withTimeoutOrNull(left.coerceAtLeast(1)) { job.await() }
                source to (result ?: Result.failure(IOException("${source.displayName} 超时")))
            }
        }
        NoticeResults.merge(results) { pages.unreachable(it) }
    }

    /** 在一个来源里搜 [keyword]：用站点自己的检索，没有检索入口的站在列表前几页里按标题筛。按日期倒序。 */
    private suspend fun searchSource(source: NotificationSource, keyword: String, depth: Int): List<Notification> {
        val site = sites[source]
        val items = if (site != null) {
            val read = SiteRead(source)
            site.search(keyword, depth, { read.unavailable() }) { read.fetch(it) }
        } else {
            OaNotices.search(keyword, depth) { readOa(it) }.also { if (it.failed) throw IOException("OA 检索结果认不出来") }.items
        }
        if (items.isEmpty() && pages.unreachable(source)) throw IOException("${source.displayName}暂时连接失败")
        return items
    }

    /** 多个来源并发搜，合并去重、按日期倒序；整体失败的来源重试一次，还不行就记进 skipped。 */
    suspend fun search(
        sources: List<NotificationSource>,
        keyword: String,
        depth: Int = 2,
    ): MergedNotificationPage = coroutineScope {
        NoticeResults.search(sources.map { source ->
            async(Dispatchers.IO) {
                source to NoticeResults.searchSource(beforeRetry = { pages.forgetFailure(source) }) {
                    searchSource(source, keyword, depth)
                }
            }
        }.awaitAll())
    }
}
