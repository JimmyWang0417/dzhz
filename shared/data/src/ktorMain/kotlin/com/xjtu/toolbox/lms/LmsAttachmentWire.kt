package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.CAS_RESPONSE_LIMIT
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.CasResponse
import com.xjtu.toolbox.auth.casAtSite
import com.xjtu.toolbox.auth.casBytes
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.takeFrom
import io.ktor.utils.io.readRemaining
import kotlinx.io.IOException
import kotlinx.io.readByteArray

internal data class LmsAttachment(val bytes: ByteArray, val mime: String)

private const val MEDIA_HOST = "media.xjtu.edu.cn"
private val lmsHost = Url(LMS_SITE_URL).host
private val mimePattern = Regex("[a-zA-Z0-9!#$&^_.+*-]+/[a-zA-Z0-9!#$&^_.+*-]+")

internal fun lmsMediaLocation(response: CasResponse): Url? {
    if (response.code !in setOf(301, 302, 303, 307, 308)) return null
    val location = response.casHeader(HttpHeaders.Location) ?: return null
    if (location.any { it <= ' ' || it.isISOControl() || it == '\\' }) return null
    return runCatching {
        URLBuilder(response.casUrl).apply {
            parameters.clear()
            fragment = ""
        }.takeFrom(location).build()
    }.getOrNull()?.takeIf { casAtSite(it.toString(), MEDIA_HOST) }
}

/** APK blob GET, with the official signed media hop on the existing anonymous Ktor client. */
internal suspend fun readLmsAttachment(
    raw: String,
    name: String,
    expectedMime: String,
    readLms: suspend (String) -> CasResponse,
    readMedia: suspend (Url) -> CasResponse,
): LmsAttachment {
    val url = if (raw.startsWith("/") && !raw.startsWith("//")) LMS_SITE_URL + raw else raw
    if (url.any { it <= ' ' || it.isISOControl() || it == '\\' }) throw IOException("附件地址无效")
    val response = when {
        casAtSite(url, lmsHost) -> readLms(url).let { response ->
            val media = lmsMediaLocation(response)
            if (media == null) response else readMedia(media)
        }
        casAtSite(url, MEDIA_HOST) -> readMedia(Url(url))
        else -> throw IOException("附件地址无效")
    }
    if (response.code != 200) throw CampusHttpError(response.code)
    val bytes = response.casBytes()
    if (bytes.isEmpty() || bytes.size > CAS_RESPONSE_LIMIT) throw IOException("附件为空或超出读取上限")
    val length = response.casHeader(HttpHeaders.ContentLength)?.toLongOrNull()
    val encoding = response.casHeader(HttpHeaders.ContentEncoding)
    if (length != null && (encoding == null || encoding.equals("identity", ignoreCase = true)) && length != bytes.size.toLong()) {
        throw IOException("附件下载不完整")
    }

    val requested = expectedMime.substringBefore(';').trim().lowercase().takeIf(mimePattern::matches)
    val received = response.casHeader(HttpHeaders.ContentType)?.substringBefore(';')?.trim()?.lowercase()
        ?.takeIf(mimePattern::matches)
    val html = requested == "text/html" || name.substringAfterLast('.').lowercase() in setOf("html", "htm")
    val preview = bytes.decodeToString(endIndex = minOf(256, bytes.size)).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
    if (!html && (received == "text/html" || preview.startsWith("<!doctype html", true) || preview.startsWith("<html", true))) {
        throw IOException("学堂未返回附件")
    }
    return LmsAttachment(bytes, requested ?: received ?: "application/octet-stream")
}

/** This caller supplies the app's anonymous client with HTTP redirects disabled. */
internal suspend fun HttpClient.readLmsMedia(url: Url): CasResponse {
    require(casAtSite(url.toString(), MEDIA_HOST))
    return prepareGet(url) {
        header(HttpHeaders.Referrer, "$LMS_SITE_URL/user/courses")
    }.execute { response ->
        val bytes = if (response.status.value == 200) {
            response.bodyAsChannel().readRemaining(CAS_RESPONSE_LIMIT + 1).readByteArray()
        } else byteArrayOf()
        if (bytes.size > CAS_RESPONSE_LIMIT) throw IOException("附件超出读取上限")
        CasResponse(url, response.status.value, bytes, response.headers)
    }
}
