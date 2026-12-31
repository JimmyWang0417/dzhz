package com.xjtu.toolbox.notification

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI

fun NotificationApi(client: OkHttpClient = siteClient) = NotificationApi(OkHttpNoticePages(client))

fun AppNoticeSource() = AppNoticeSource(NotificationApi())

/** 人机验证、连不上的域名见 [XjtuSiteFetcher]。 */
internal class OkHttpNoticePages(private val client: OkHttpClient) : NoticePages {
    override suspend fun page(url: String): String = withContext(Dispatchers.IO) { fetchSitePage(client, url) }

    override suspend fun submit(request: OaNoticeRequest): String = withContext(Dispatchers.IO) {
        // 按字节发：给字符串的话 OkHttp 会在类型后面补 charset，OA 就认不出中文关键词，一条都搜不到
        val post = Request.Builder().url(request.url).post(request.form.orEmpty().encodeToByteArray().toRequestBody(FORM))
        request.headers.forEach { (name, value) -> post.header(name, value) }
        client.newCall(post.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for OA search")
            response.body.string()
        }
    }

    override fun unreachable(source: NotificationSource): Boolean = isDomainFailed(source.domain)
    override fun forgetFailure(source: NotificationSource) = forgetDomainFailure(source.domain)

    private val NotificationSource.domain: String get() = URI(baseUrl).host

    private companion object {
        val FORM = "application/x-www-form-urlencoded".toMediaType()
    }
}
