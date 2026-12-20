package com.xjtu.toolbox.server

import com.xjtu.toolbox.lms.LmsBulletin
import com.xjtu.toolbox.lms.LmsBulletinAuthor
import com.xjtu.toolbox.lms.LmsUpload
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LmsBulletinProjectionTest {
    private fun roundTrip(items: List<LmsBulletin>): List<LmsBulletin> {
        val response = ApiJson.encodeToString(ApiEnvelope.ok(items.toBulletinsData()))
        for (field in listOf("downloadUrl", "previewUrl", "attachmentUrl", "session-only.invalid")) {
            assertFalse(response.contains(field), field)
        }
        val data = ApiJson.parseToJsonElement(response).jsonObject.getValue("data").jsonObject
        // 与 CampusLmsApi 的列表和详情消费端使用相同的模型和缺省值。
        return AppJson.decodeFromJsonElement(data.getValue("bulletins"))
    }

    @Test fun bulletinAttachmentsKeepMetadataButNeverExposeSessionUrls() {
        val file = LmsUpload(
            id = 17, name = "通知.pdf", type = "pdf", size = 4_500_000_000L, referenceId = 7,
            status = "ready", createdAt = "2026-01-01", updatedAt = "2026-02-01", activityId = 9, courseId = 12,
            downloadUrl = "https://session-only.invalid/download",
            previewUrl = "https://session-only.invalid/preview",
            attachmentUrl = "https://session-only.invalid/attachment",
        )
        val org = LmsBulletin(
            id = 1, title = "公告", content = "<p>正文</p>", createdAt = "2026-01-01",
            updatedAt = "2026-02-01", createdBy = LmsBulletinAuthor(4, "作者"), updatedBy = LmsBulletinAuthor(5, "编辑"),
            startTime = "2026-02-01", endTime = "2026-03-01", targets = listOf("all"), targetsName = listOf("全校"),
            classificationId = 6, classificationName = "教学", uploads = listOf(file),
        )
        val course = LmsBulletin(id = 2, courseId = 12, uploads = listOf(file))
        val metadata = listOf(file.copy(downloadUrl = "", previewUrl = "", attachmentUrl = ""))
        assertEquals(listOf(org.copy(uploads = metadata), course.copy(uploads = metadata)), roundTrip(listOf(org, course)))
        assertEquals(course.copy(uploads = metadata), roundTrip(listOf(course)).single())
        assertEquals(emptyList(), roundTrip(emptyList()))
    }
}
