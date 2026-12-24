package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.CAS_RESPONSE_LIMIT
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.CasResponse
import com.xjtu.toolbox.auth.CasLoginPages
import com.xjtu.toolbox.auth.casAtSite
import com.xjtu.toolbox.auth.casBytes
import com.xjtu.toolbox.auth.casHeader
import com.xjtu.toolbox.auth.casUrl
import com.xjtu.toolbox.media.copyDownloadChunks
import com.xjtu.toolbox.media.downloadTimeout
import com.xjtu.toolbox.media.readDownloadBlock
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.takeFrom
import io.ktor.utils.io.readRemaining
import kotlinx.io.IOException
import kotlinx.io.readByteArray

internal data class LmsAttachment(val bytes: ByteArray, val mime: String)

internal fun isLmsMediaUrl(url: String) = casAtSite(url, "media.xjtu.edu.cn")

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
    }.getOrNull()?.takeIf { isLmsMediaUrl(it.toString()) }
}

/** APK blob GET, with the official signed media hop on the existing anonymous Ktor client. */
internal suspend fun readLmsAttachment(
    raw: String,
    name: String,
    expectedMime: String,
    readLms: suspend (String) -> CasResponse,
    readMedia: suspend (Url) -> CasResponse,
): LmsAttachment {
    val url = attachmentUrl(raw)
    val response = when {
        casAtSite(url, LMS_SITE_HOST) -> readLms(url).let { response ->
            val media = lmsMediaLocation(response)
            if (media == null) response else readMedia(media)
        }
        isLmsMediaUrl(url) -> readMedia(Url(url))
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

    return LmsAttachment(bytes, attachmentMime(name, expectedMime, response.headers, bytes))
}

private fun attachmentUrl(raw: String): String {
    val url = if (raw.startsWith("/") && !raw.startsWith("//")) LMS_SITE_URL + raw else raw
    if (url.any { it <= ' ' || it.isISOControl() || it == '\\' }) throw IOException("附件地址无效")
    return url
}

private fun attachmentMime(name: String, expectedMime: String, headers: Headers, bytes: ByteArray): String {
    val requested = expectedMime.substringBefore(';').trim().lowercase().takeIf(mimePattern::matches)
    val received = headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()?.lowercase()
        ?.takeIf(mimePattern::matches)
    val html = requested == "text/html" || name.substringAfterLast('.').lowercase() in setOf("html", "htm")
    val preview = bytes.decodeToString(endIndex = minOf(256, bytes.size)).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
    if (!html && (received == "text/html" || preview.startsWith("<!doctype html", true) || preview.startsWith("<html", true))) {
        throw IOException("学堂未返回附件")
    }
    return requested ?: received ?: "application/octet-stream"
}

internal data class LmsSavedAttachment(val size: Long, val mime: String)

/** Same private output for a direct attachment or the approved anonymous media hop. */
internal class LmsDownloadBody(
    private val name: String,
    private val mime: String,
    private val sink: (ByteArray) -> Unit,
) {
    private var published: LmsSavedAttachment? = null

    suspend fun receive(response: HttpResponse, mayBeLogin: Boolean): ByteArray {
        check(published == null)
        if (response.status.value != 200) throw CampusHttpError(response.status.value)
        val channel = response.bodyAsChannel()
        val prefix = channel.readDownloadBlock(8192L)
        val text = prefix.decodeToString().trimStart()
        // Give the session controller its normal evidence before a re-authentication.
        if (mayBeLogin && text.startsWith('<') && CasLoginPages.isAuthFailureResponse(text)) return prefix
        if (prefix.isEmpty()) throw IOException("附件为空")
        val contentType = attachmentMime(name, mime, response.headers, prefix)
        val encoding = response.headers[HttpHeaders.ContentEncoding]
        val expected = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            ?.takeIf { encoding == null || encoding.equals("identity", ignoreCase = true) }
        if (expected != null && expected < prefix.size) throw IOException("附件下载不完整")
        sink(prefix)
        val rest = channel.copyDownloadChunks(expected?.minus(prefix.size)) { bytes, _ -> sink(bytes) }
        published = LmsSavedAttachment(prefix.size + rest, contentType)
        return prefix
    }

    fun result(): LmsSavedAttachment = published ?: throw IOException("附件未完整下载")
}

internal suspend fun streamLmsAttachment(
    raw: String,
    body: LmsDownloadBody,
    readLms: suspend (String) -> CasResponse,
    anonymous: HttpClient,
): LmsSavedAttachment {
    val url = attachmentUrl(raw)
    val media = when {
        casAtSite(url, LMS_SITE_HOST) -> lmsMediaLocation(readLms(url))
        isLmsMediaUrl(url) -> Url(url)
        else -> throw IOException("附件地址无效")
    }
    if (media != null) {
        anonymous.prepareGet(media) {
            downloadTimeout()
            header(HttpHeaders.Referrer, LmsLogin.COURSES_URL)
        }.execute { body.receive(it, mayBeLogin = false) }
    }
    return body.result()
}

/** This caller supplies the app's anonymous client with HTTP redirects disabled. */
internal suspend fun HttpClient.readLmsMedia(url: Url): CasResponse {
    require(isLmsMediaUrl(url.toString()))
    return prepareGet(url) {
        header(HttpHeaders.Referrer, LmsLogin.COURSES_URL)
    }.execute { response ->
        val bytes = if (response.status.value == 200) {
            response.bodyAsChannel().readRemaining(CAS_RESPONSE_LIMIT + 1).readByteArray()
        } else byteArrayOf()
        if (bytes.size > CAS_RESPONSE_LIMIT) throw IOException("附件超出读取上限")
        CasResponse(url, response.status.value, bytes, response.headers)
    }
}


/** Use the existing redirect-disabled public client. No site headers or login retry for other origins. */
internal suspend fun HttpClient.lmsInlineImage(
    raw: String, authenticated: suspend (String) -> ByteArray?,
): ByteArray? = readLmsInlineImage(raw, authenticated) { target ->
    prepareGet(target).execute { response ->
        if (response.status.value != 200) return@execute null
        val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (length != null && length !in 1..CAS_RESPONSE_LIMIT) return@execute null
        val bytes = response.bodyAsChannel().readRemaining(CAS_RESPONSE_LIMIT + 1).readByteArray()
        if (bytes.isEmpty() || bytes.size > CAS_RESPONSE_LIMIT) return@execute null
        if (length != null && response.headers[HttpHeaders.ContentEncoding] == null &&
            bytes.size.toLong() != length) return@execute null
        attachmentMime("", "", response.headers, bytes)
        bytes
    }
}
