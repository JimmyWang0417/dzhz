package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class LmsSubmissionParseTest {
    @Test
    fun skipsMalformedRowsAndUsesTheSiteUrlForEveryUpload() {
        val data = AppJson.parseToJsonElement(
            """
            {
              "list": [null, {
                "id": 1,
                "uploads": [false, {"id": 2}],
                "submission_correct": {"uploads": [null, {"id": 3}]}
              }],
              "uploads": [null, {"id": 4}]
            }
            """.trimIndent()
        ).jsonObject

        val baseUrl = "https://lms.example.test"
        val result = extractSubmissionList(data, baseUrl)
        val submission = result.list.single()
        assertEquals(1, submission.id)
        assertEquals("$baseUrl/api/uploads/2/blob", submission.uploads.single().downloadUrl)
        assertEquals("$baseUrl/api/uploads/3/blob", submission.submissionCorrect.uploads.single().downloadUrl)
        assertEquals("$baseUrl/api/uploads/4/blob", result.uploads.single().downloadUrl)
        assertEquals("$LMS_SITE_URL/api/uploads/4/blob", extractSubmissionList(data).uploads.single().downloadUrl)
    }
}
