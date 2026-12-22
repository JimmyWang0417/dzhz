package com.xjtu.toolbox.notification

import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.io.readByteArray

/** The caller supplies the redirect-disabled public client, never a campus login session. */
internal class KtorNoticeSource(private val public: HttpClient) : NoticeSource {
    private val sites = NotificationSource.entries.associateWith(::CampusNoticeSite)
    private val limit = Semaphore(4)

    private suspend fun request(
        url: String,
        headers: Map<String, String> = mapOf("User-Agent" to NOTICE_USER_AGENT),
        form: String? = null,
        allowMissingList: Boolean = false,
    ): String = public.prepareRequest(url) {
        headers.forEach { (name, value) -> header(name, value) }
        if (form != null) {
            method = HttpMethod.Post
            setBody(form)
        }
    }.execute { response ->
        if (response.status.value == 404 && allowMissingList) return@execute ""
        check(response.status.value == 200)
        val max = 8 * 1024 * 1024
        val bytes = response.bodyAsChannel().readRemaining(max.toLong() + 1).readByteArray()
        check(bytes.isNotEmpty() && bytes.size <= max)
        bytes.decodeToString().also { html ->
            check("dynamic_challenge" !in html && "challengeId" !in html) { "通知来源需要网站验证" }
        }
    }

    private suspend fun readOa(query: OaNoticeRequest) = request(query.url, query.headers, query.form)

    private suspend fun load(source: NotificationSource, page: Int, keyword: String?): NotificationPage =
        limit.withPermit {
            try {
                if (source == NotificationSource.OA) {
                    if (keyword == null) OaNotices.page(page) { readOa(it) }
                    else OaNotices.search(keyword) { readOa(it) }
                } else {
                    val site = sites.getValue(source)
                    // A missing list can move to another path. A failed connection cannot.
                    var unavailable = false
                    suspend fun read(url: String): String = try {
                        currentCoroutineContext().ensureActive()
                        request(url, allowMissingList = "?" !in url)
                    } catch (failure: Exception) {
                        currentCoroutineContext().ensureActive()
                        unavailable = true
                        throw failure
                    }
                    if (keyword == null) site.page(page, { unavailable }) { read(it) }
                    else NotificationPage(site.search(keyword, 2, { unavailable }) { read(it) }, false)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                NotificationPage(emptyList(), false, failed = true)
            }
        }

    override suspend fun page(source: NotificationSource, page: Int) = load(source, page, null)

    override suspend fun merged(sources: List<NotificationSource>, page: Int) =
        mergedWithin(sources, page, null)

    suspend fun mergedWithin(sources: List<NotificationSource>, page: Int, deadlineMs: Long?) = coroutineScope {
        NoticeResults.merge(sources.map { site ->
            async(Dispatchers.Default) {
                val result = if (deadlineMs == null) load(site, page, null)
                    else withTimeoutOrNull(deadlineMs) { load(site, page, null) }
                        ?: NotificationPage(emptyList(), false, failed = true)
                site to Result.success(result)
            }
        }.awaitAll())
    }

    override suspend fun search(sources: List<NotificationSource>, keyword: String) = coroutineScope {
        NoticeResults.search(sources.map { site ->
            async(Dispatchers.Default) {
                site to NoticeResults.searchSource {
                    load(site, 1, keyword).also { check(!it.failed) }.items
                }
            }
        }.awaitAll())
    }
}
