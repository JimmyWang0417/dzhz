package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.casAtSite
import io.ktor.client.HttpClient
import io.ktor.client.request.headers
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Uses the existing anonymous, no-redirect client. No LMS cookie or password crosses to RMS. */
internal suspend fun HttpClient.readLmsReplay(request: LmsReplayRequest.Rms): JsonObject? {
    require(casAtSite(request.url, LMS_REPLAY_ORIGIN.removePrefix("https://")))
    return prepareGet(request.url) {
        headers {
            append(HttpHeaders.Referrer, "$LMS_SITE_URL/user/courses")
            append(HttpHeaders.Accept, "application/json, text/plain, */*")
            request.headers.forEach { (name, value) -> append(name, value) }
        }
    }.execute { response ->
        if (!response.status.isSuccess()) return@execute null
        val limit = 8L * 1024 * 1024
        val body = response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
        if (body.isEmpty() || body.size > limit) return@execute null
        try {
            Json.parseToJsonElement(body.decodeToString()) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
