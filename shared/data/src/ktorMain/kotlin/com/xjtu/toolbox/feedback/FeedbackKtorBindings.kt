// l10n-ignore-file
package com.xjtu.toolbox.feedback

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.utils.io.readRemaining
import kotlin.concurrent.Volatile
import kotlinx.io.IOException
import kotlinx.io.readByteArray

/** 仅注入公共匿名客户端，不带校园 Cookie、鉴权或重定向。 */
@Volatile
internal var publicFeedbackClient: HttpClient? = null

internal actual suspend fun feedbackRequest(
    url: String,
    body: String?,
    headers: Map<String, String>,
): Pair<Int, String> {
    require(url.startsWith("https://"))
    return checkNotNull(publicFeedbackClient).prepareRequest(url) {
        headers.forEach { (name, value) -> header(name, value) }
        if (body != null) {
            method = HttpMethod.Post
            header(HttpHeaders.ContentType, "application/json; charset=utf-8")
            setBody(body.encodeToByteArray())
        }
    }.execute { response ->
        val limit = 2_000_000L
        val bytes = response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
        if (bytes.size > limit) throw IOException("响应过大")
        response.status.value to bytes.decodeToString()
    }
}

/** 用同一个匿名客户端取一份公开文本；对方没给 200 返回 null，连不上抛异常。 */
suspend fun publicTextOrNull(url: String): String? = feedbackRequest(url, null, emptyMap()).let { (status, text) -> text.takeIf { status == 200 } }
