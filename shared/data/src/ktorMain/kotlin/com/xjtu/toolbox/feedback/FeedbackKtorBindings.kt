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

/** Installed with the public client only, without school cookies, authentication or redirects. */
@Volatile
internal var publicFeedbackClient: HttpClient? = null

internal actual suspend fun feedbackRequest(url: String, body: String?): Pair<Int, String> =
    feedbackRequest(url, body, emptyMap())

internal suspend fun feedbackRequest(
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
