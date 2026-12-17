package com.xjtu.toolbox.auth

import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlinx.io.IOException
import kotlinx.io.readByteArray

/** Public requests never have access to a campus session's cookie jar. */
internal suspend fun HttpClient.publicText(url: String, form: String?): String {
    require(Url(url).protocol == URLProtocol.HTTPS)
    return prepareRequest(url) {
        if (form != null) {
            method = HttpMethod.Post
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(form)
        }
    }.execute { response ->
        if (response.status.value != 200) throw IOException("服务返回 HTTP " + response.status.value)
        val bytes = response.bodyAsChannel().readRemaining(8L * 1024 * 1024 + 1).readByteArray()
        if (bytes.isEmpty() || bytes.size > 8 * 1024 * 1024) throw IOException("数据为空或过大")
        bytes.decodeToString()
    }
}

/** Icons are fetched only by the anonymous, no-redirect client. */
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
