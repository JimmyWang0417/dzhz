// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.core.net.toolboxEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.utils.io.readRemaining
import kotlinx.io.IOException
import kotlinx.io.readByteArray

/** No cookie storage or redirects. Account requests use an isolated CAS client. */
internal val ktorCampusPublicClient by lazy {
    HttpClient(toolboxEngine()) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 20_000
        }
    }
}

/** 匿名公开请求不得访问任何校园会话的 Cookie 存储。 */
internal suspend fun HttpClient.publicText(url: String, form: String?): String {
    require(Url(url).protocol == URLProtocol.HTTPS)
    return prepareRequest(url) {
        if (form != null) {
            method = HttpMethod.Post
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(form)
        }
    }.execute { response ->
        if (response.status.value != 200) throw CampusHttpError(response.status.value)
        val bytes = response.bodyAsChannel().readRemaining(8L * 1024 * 1024 + 1).readByteArray()
        if (bytes.isEmpty() || bytes.size > 8 * 1024 * 1024) throw IOException("数据为空或过大")
        bytes.decodeToString()
    }
}

/** 仅通过匿名且不跟随重定向的客户端拉取校内域名图标。 */
internal suspend fun HttpClient.campusIcon(raw: String): ByteArray? {
    val target = Url(raw)
    if (!target.isCasOrigin()) return null
    return prepareGet(target).execute { response ->
        if (response.status.value != 200) return@execute null
        val limit = 1024L * 1024
        response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
            .takeIf { it.isNotEmpty() && it.size <= limit }
    }
}
