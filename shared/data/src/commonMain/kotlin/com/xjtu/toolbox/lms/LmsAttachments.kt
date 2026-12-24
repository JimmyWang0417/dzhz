package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.util.safeStringOrNull
import io.ktor.http.Url
import io.ktor.http.URLProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/** 下载与图片预览优先走原始 blob 地址，再回退到附件 URL。 */
internal fun lmsUploadContentUrl(
    upload: LmsUpload,
    allowPreview: Boolean,
    baseUrl: String = LMS_SITE_URL,
): String? {
    if (upload.downloadUrl.isNotBlank()) return upload.downloadUrl
    if (upload.id > 0) return "$baseUrl/${LmsPath.BLOB.path(upload.id)}"
    if (upload.attachmentUrl.isNotBlank()) return upload.attachmentUrl
    return upload.previewUrl.takeIf { allowPreview && it.isNotBlank() }
}

/** 按原始上传文件名将批注附件链接补充到已有提交记录。 */
internal suspend fun LmsSubmissionListResponse.withMarkedAttachments(
    request: suspend (submissionId: Int) -> JsonObject?,
): LmsSubmissionListResponse = copy(list = list.map { item ->
    if (item.uploads.isEmpty()) return@map item
    val data = fetchMarkedData(item.id, request) ?: return@map item
    val nameToUrl = extractMarkedUrlMap(data)
    if (nameToUrl.isEmpty()) item else item.copy(uploads = item.uploads.map { upload ->
        nameToUrl[upload.name.lowercase()]?.let { upload.copy(attachmentUrl = it) } ?: upload
    })
})

private suspend fun fetchMarkedData(
    submissionId: Int,
    request: suspend (submissionId: Int) -> JsonObject?,
): JsonObject? = try {
    request(submissionId)
} catch (cancel: CancellationException) {
    throw cancel
} catch (switched: AccountSwitchedException) {
    throw switched
} catch (_: Exception) {
    null
}

private fun extractMarkedUrlMap(data: JsonObject): Map<String, String> = buildMap {
    data["rules"].safeArray().forEach { node ->
        val rule = node.safeObject() ?: return@forEach
        val name = (rule["origin_upload_name"].safeStringOrNull()
            ?: rule["origin_name"].safeStringOrNull()
            ?: rule["name"].safeStringOrNull())?.trim()
        val url = (rule["marked_attachment_url"].safeStringOrNull()
            ?: rule["attachment_url"].safeStringOrNull()
            ?: rule["url"].safeStringOrNull())?.trim()
        if (!name.isNullOrEmpty() && !url.isNullOrEmpty()) put(name.lowercase(), url)
    }
}

/** 仅思源学堂同源图片携带登录态，其余内联图片统一走匿名通道。 */
internal suspend fun readLmsInlineImage(
    raw: String,
    authenticated: suspend (String) -> ByteArray?,
    anonymous: suspend (String) -> ByteArray?,
): ByteArray? {
    val target = parseSafeImageUrl(raw) ?: return null
    return try {
        if (target.host.equals(LMS_SITE_HOST, ignoreCase = true)) authenticated(target.toString())
        else anonymous(target.toString())
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (switched: AccountSwitchedException) {
        throw switched
    } catch (_: Exception) {
        null
    }
}

private fun parseSafeImageUrl(raw: String): Url? {
    if (raw.any { it <= ' ' || it.isISOControl() || it == '\\' }) return null
    val absolute = when {
        raw.startsWith("//") -> return null
        raw.startsWith("/") -> LMS_SITE_URL + raw
        raw.startsWith("https://", ignoreCase = true) -> raw
        else -> return null
    }
    val target = runCatching { Url(absolute) }.getOrNull() ?: return null
    val valid = target.protocol == URLProtocol.HTTPS &&
        target.port == 443 &&
        target.host.isNotBlank() &&
        target.user == null &&
        target.password == null
    return target.takeIf { valid }
}
