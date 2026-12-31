// l10n-ignore-file
package com.xjtu.toolbox.notification

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeoutException
import kotlin.time.TimeSource

/**
 * 安卓、桌面和网页服务端取通知。这里只管发请求（人机验证、断网域名见 [XjtuSiteFetcher]）和并发、限时；
 * 列表、翻页、站内搜索怎么解析在公共层的 [CampusNoticeSite] 和 [OaNotices]，各端一份。
 */
class NotificationApi(
    private val client: OkHttpClient = siteClient
) {
    /** 限时取通知时，超时没回来的抓取留在这里自己跑完（见 [getMergedNotificationsWithSkipped] 的 deadlineMs）。 */
    private val detachedFetches = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val sites = NotificationSource.entries.filter { it != NotificationSource.OA }.associateWith(::CampusNoticeSite)

    private val NotificationSource.domain: String get() = URI(baseUrl).host

    /**
     * 对一个学院站的一次取数。连不上、过不了人机验证时整站都取不到，不再逐个去试备选路径：
     * 白发上百个请求，中途碰巧放行还会把别的栏目当成这个来源的通知。
     */
    private inner class SiteRead(private val domain: String) {
        private var blocked = false

        fun unavailable(): Boolean = blocked || isDomainFailed(domain)

        fun fetch(url: String): String = try {
            fetchSitePage(client, url)
        } catch (failure: SiteChallengeException) {
            blocked = true
            throw failure
        }
    }

    private fun readOa(request: OaNoticeRequest): String {
        // 列表页也挂着站群的人机验证；检索是表单提交，直接发
        val form = request.form ?: return fetchSitePage(client, request.url)
        // 按字节发：给字符串的话 OkHttp 会在类型后面补 charset，OA 就认不出中文关键词，一条都搜不到
        val post = Request.Builder().url(request.url).post(form.encodeToByteArray().toRequestBody(FORM))
        request.headers.forEach { (name, value) -> post.header(name, value) }
        return client.newCall(post.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for OA search")
            response.body.string()
        }
    }

    fun getNotificationPage(source: NotificationSource, page: Int = 1): NotificationPage {
        val failed = NotificationPage(emptyList(), hasMore = false, failed = true)
        if (isDomainFailed(source.domain)) return failed
        val site = sites[source]
        if (site != null) {
            val read = SiteRead(source.domain)
            return site.page(page, read::unavailable, read::fetch)
        }
        return try {
            OaNotices.page(page, ::readOa)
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
                source to (result ?: Result.failure(TimeoutException("${source.displayName} 超时")))
            }
        }
        NoticeResults.merge(results) { isDomainFailed(it.domain) }
    }

    /** 在一个来源里搜 [keyword]：用站点自己的检索，没有检索入口的站在列表前几页里按标题筛。按日期倒序。 */
    private fun searchSource(source: NotificationSource, keyword: String, pages: Int): List<Notification> {
        val site = sites[source]
        val items = if (site != null) {
            val read = SiteRead(source.domain)
            site.search(keyword, pages, read::unavailable, read::fetch)
        } else {
            OaNotices.search(keyword, pages, ::readOa).also { if (it.failed) throw IOException("OA 检索结果认不出来") }.items
        }
        if (items.isEmpty() && isDomainFailed(source.domain)) throw IOException("${source.displayName}暂时连接失败")
        return items
    }

    /** 多个来源并发搜，合并去重、按日期倒序；整体失败的来源重试一次，还不行就记进 skipped。 */
    suspend fun search(
        sources: List<NotificationSource>,
        keyword: String,
        pages: Int = 2,
    ): MergedNotificationPage = coroutineScope {
        NoticeResults.search(sources.map { source ->
            async(Dispatchers.IO) {
                source to NoticeResults.searchSource(beforeRetry = { forgetDomainFailure(source.domain) }) {
                    searchSource(source, keyword, pages)
                }
            }
        }.awaitAll())
    }

    private companion object {
        val FORM = "application/x-www-form-urlencoded".toMediaType()
    }
}
