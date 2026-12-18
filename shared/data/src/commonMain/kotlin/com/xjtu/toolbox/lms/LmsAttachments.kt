package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/** Download and image preview use the original blob before considering attachment URLs. */
internal fun lmsUploadContentUrl(
    upload: LmsUpload,
    allowPreview: Boolean,
    baseUrl: String = LMS_SITE_URL,
): String? {
    if (upload.downloadUrl.isNotBlank()) return upload.downloadUrl
    if (upload.id > 0) return "$baseUrl/api/uploads/${upload.id}/blob"
    if (upload.attachmentUrl.isNotBlank()) return upload.attachmentUrl
    return upload.previewUrl.takeIf { allowPreview && it.isNotBlank() }
}

/** Annotation links supplement existing submissions by original upload name. */
internal suspend fun LmsSubmissionListResponse.withMarkedAttachments(
    request: suspend (submissionId: Int) -> JsonObject?,
): LmsSubmissionListResponse = copy(list = list.map { item ->
    if (item.uploads.isEmpty()) return@map item
    val data = try {
        request(item.id)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (switched: AccountSwitchedException) {
        throw switched
    } catch (_: Exception) {
        null
    } ?: return@map item
    val nameToUrl = buildMap {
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
    if (nameToUrl.isEmpty()) item else item.copy(uploads = item.uploads.map { upload ->
        nameToUrl[upload.name.lowercase()]?.let { upload.copy(attachmentUrl = it) } ?: upload
    })
})
