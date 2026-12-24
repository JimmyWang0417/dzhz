package com.xjtu.toolbox.faculty

import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.brotli.BrotliInterceptor
import java.util.concurrent.TimeUnit

/** Android 和 JVM 的教师 API。检索、筛选和主页规则由 [FacultyDirectSource] 共享。 */
class FacultyApi(
    private val client: OkHttpClient = defaultClient
) {
    private val source = FacultyDirectSource(
        transport = FacultyDirectTransport { request ->
            withContext(Dispatchers.IO) {
                val call = Request.Builder().url(request.url).get()
                request.headers.forEach { (name, value) -> call.header(name, value) }
                client.newCall(call.build()).execute().use { response ->
                    FacultyDirectResponse(response.code, response.body?.string().orEmpty())
                }
            }
        },
        unwrapHomepageUrl = WebVpnUtil::getOriginalUrl,
    )

    companion object {
        /** 全进程一份，见 [HttpClients]。 */
        private val defaultClient: OkHttpClient by lazy {
            HttpClients.base.newBuilder()
                .addInterceptor(BrotliInterceptor)
                .followRedirects(true)
                .followSslRedirects(true)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
        }

        const val FACULTY_HOST = FacultyUrls.FACULTY_HOST
        const val HOMEPAGE_HOST = FacultyUrls.HOMEPAGE_HOST
        const val MAX_PAGE_SIZE = FacultyDirectSource.MAX_PAGE_SIZE
        const val DEFAULT_PAGE_SIZE = FacultyDirectSource.DEFAULT_PAGE_SIZE

        internal fun looksLikeJson(body: String): Boolean = FacultyUrls.looksLikeJson(body)

        internal fun normalizeHomepage(raw: String): String =
            FacultyUrls.normalizeHomepage(raw, WebVpnUtil::getOriginalUrl)

        internal fun siteOf(url: String): String? = FacultyUrls.siteOf(url)

        fun absoluteUrl(path: String, host: String = HOMEPAGE_HOST): String = FacultyUrls.absoluteUrl(path, host)
    }

    suspend fun search(
        query: FacultySearchQuery = FacultySearchQuery(),
        page: Int = 1,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        profileLength: Int = 400,
    ): FacultySearchPage = source.search(query, page, pageSize, profileLength)

    suspend fun searchAll(
        query: FacultySearchQuery = FacultySearchQuery(),
        limit: Int = 500,
        pageSize: Int = MAX_PAGE_SIZE,
        profileLength: Int = 200,
        onProgress: ((loaded: Int, total: Int) -> Unit)? = null,
    ): List<FacultyMember> = source.searchAll(query, limit, pageSize, profileLength, onProgress)

    suspend fun loadFilters(): FacultyFilters = source.filters()

    suspend fun fetchHomepage(member: FacultyMember): HomepageResult = source.homepage(member)

    internal fun parseSection(html: String): Pair<List<String>, Boolean> = FacultyHtml.parseSection(html)

    internal fun parseHomepage(html: String, url: String): FacultyProfile = FacultyHtml.parseHomepage(html, url)
}
