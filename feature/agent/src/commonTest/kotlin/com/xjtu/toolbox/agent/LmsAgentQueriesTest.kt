package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.demo.DemoLmsSource
import com.xjtu.toolbox.lms.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlin.time.Clock

class LmsAgentQueriesTest {
    private val activity = LmsActivity(id = 12, courseId = 3, title = "课堂练习", type = LmsActivityType.HOMEWORK,
        description = "<b>说明内容</b> https://example.invalid/?signature=SECRET",
        submissionList = LmsSubmissionListResponse(listOf(LmsSubmissionItem(
            content = "//example.invalid/document?token=SECRET",
            instructorComment = """<a href="https://example.invalid/?signature=SECRET">反馈</a>"""))),
        uploads = listOf(LmsUpload(id = 4, name = "作业.pdf",
            downloadUrl = "https://example.invalid/?signature=SECRET", previewUrl = "private-preview")))
    private var owner = true
    private var reads = 0
    private var changeAccount = false
    private val source = object : LmsSource by DemoLmsSource(Clock.System) {
        override suspend fun myCourses(): List<LmsCourseSummary> {
            reads++
            if (changeAccount) owner = false
            return listOf(LmsCourseSummary(id = 3, name = "测试课堂"))
        }
        override suspend fun courseOutline(courseId: Int): LmsCourseOutline {
            reads++
            return LmsCourseOutline(listOf(activity), homeworkSubmitted = mapOf(12 to false))
        }
        override suspend fun activityDetail(activityId: Int, brief: LmsActivity?): LmsActivity {
            reads++
            return activity
        }
        override suspend fun todos() = emptyList<LmsTodo>()
        override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = fail("unexpected download")
        override suspend fun markNotificationsRead(): Boolean = fail("unexpected receipt")
        override suspend fun submitLocally(activityId: Int): LmsActivity = fail("unexpected submission")
    }
    private val query = LmsAgentQueries(source, null, { emptyList() })
    private val args = buildJsonObject { put("course_id", 3); put("activity_id", 12) }

    @Test fun courseListAndActivitiesUseTheSameReader() = runTest {
        assertContains(query.query("get_lms", buildJsonObject {}).text, "测试课堂")
        val result = query.query("get_lms", args)
        assertContains(result.text, "课堂练习")
        assertContains(result.text, "未交")
        assertContains(query.query("get_lms", buildJsonObject { put("scope", "assignments") }).text, "思源待交")
    }

    @Test fun detailsContainMetadataButNoSignedAddress() = runTest {
        val result = query.query("get_lms_activity", args)
        assertContains(result.text, "说明内容")
        assertContains(result.text, "反馈")
        assertContains(result.text, "作业.pdf")
        assertIs<LmsFileWidget>(result.widget)
        for (s in listOf(result.text, result.widget.toString())) {
            assertFalse("SECRET" in s)
            assertFalse("private-preview" in s)
        }
        assertEquals(3, reads)
    }

    @Test fun metadataDoesNotOpenFiles() = runTest {
        assertFailsWith<IllegalArgumentException> {
            query.query("get_lms_activity", buildJsonObject { put("file", "4") })
        }
        assertEquals(0, reads)
    }

    @Test fun accountChangeStopsBeforeCourseOutline() = runTest {
        changeAccount = true
        assertFailsWith<StaleSessionOperation> {
            withSessionGuard({ owner }) { query.query("get_lms_activity", args) }
        }
        assertEquals(1, reads)
    }

    @Test fun saveAttachmentMapsAllDownloadResultsAndChecksMatches() = runTest {
        val byId = buildJsonObject { put("course_id", 3); put("activity_id", 12); put("file", "4") }
        val okReply = query.saveAttachment(byId) { job ->
            assertEquals("作业.pdf", job.name)
            assertEquals(4, job.upload?.id)
            LmsDownloadResult.Ok
        }
        assertContains(okReply, "ok: saved")
        assertContains(okReply, "下载管理")

        val noRecordReply = query.saveAttachment(byId) { LmsDownloadResult.SavedWithoutRecord }
        assertContains(noRecordReply, "ok: saved")
        assertContains(noRecordReply, "未写入下载记录")

        assertContains(query.saveAttachment(byId) { LmsDownloadResult.Forbidden }, "forbidden")
        assertContains(query.saveAttachment(byId) { LmsDownloadResult.Failed }, "write")

        val missing = buildJsonObject { put("course_id", 3); put("activity_id", 12); put("file", "不存在.pdf") }
        assertContains(query.saveAttachment(missing) { fail("must not save") }, "not_found")

        val multi = activity.copy(
            uploads = activity.uploads + LmsUpload(id = 5, name = "作业2.pdf", downloadUrl = "https://example.invalid/2"),
        )
        val multiSource = object : LmsSource by source {
            override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) = multi
        }
        val ambiguous = LmsAgentQueries(multiSource, null, { emptyList() }).saveAttachment(
            buildJsonObject { put("course_id", 3); put("activity_id", 12); put("file", "作业") },
        ) { fail("must not save ambiguous match") }
        assertContains(ambiguous, "ambiguous_file")
        assertContains(ambiguous, "file=4")
        assertContains(ambiguous, "file=5")
    }

    @Test fun readAttachmentSupportsExactFuzzyAmbiguousMissingAndImages() = runTest {
        val uploads = listOf(
            LmsUpload(id = 4, name = "作业一.pdf", downloadUrl = "https://example.invalid/a"),
            LmsUpload(id = 5, name = "作业二.pdf", downloadUrl = "https://example.invalid/b"),
            LmsUpload(id = 6, name = "答案.png", downloadUrl = "https://example.invalid/c"),
        )
        val fileSource = object : LmsSource by source {
            override suspend fun activityDetail(activityId: Int, brief: LmsActivity?): LmsActivity =
                activity.copy(uploads = uploads)
            override suspend fun uploadBytes(upload: LmsUpload): ByteArray = upload.name.encodeToByteArray()
        }
        val readerQuery = LmsAgentQueries(
            fileSource,
            null,
            { emptyList() },
            readAttachment = { name, bytes, _ ->
                "read:$name:${bytes.decodeToString()}" to if (name.endsWith(".png")) listOf("data:image/png;base64,AA") else emptyList()
            },
        )
        fun fileArgs(file: String) = buildJsonObject { put("course_id", 3); put("activity_id", 12); put("file", file) }

        val byId = readerQuery.query("get_lms_activity", fileArgs("4"))
        assertEquals("read:作业一.pdf:作业一.pdf", byId.text)

        val byFuzzy = readerQuery.query("get_lms_activity", fileArgs("答案"))
        assertEquals("read:答案.png:答案.png", byFuzzy.text)

        val sink = AgentCallSink()
        kotlinx.coroutines.withContext(sink) {
            readerQuery.query("get_lms_activity", fileArgs("6"))
        }
        assertEquals(listOf("data:image/png;base64,AA"), sink.images)

        val ambiguous = readerQuery.query("get_lms_activity", fileArgs("作业"))
        assertContains(ambiguous.text, "ambiguous_file")
        assertContains(ambiguous.text, "file=4")
        assertContains(ambiguous.text, "file=5")

        val missing = readerQuery.query("get_lms_activity", fileArgs("不存在"))
        assertContains(missing.text, "not_found")
    }
}
