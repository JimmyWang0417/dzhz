package com.xjtu.toolbox.lms

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class LmsClassroomQuizTest {
    private fun detail(body: String) = parseClassroomQuizDetail(Json.parseToJsonElement(body), 7, 12)
    private fun result(body: String) = parseClassroomQuizResult(Json.parseToJsonElement(body), 7, 12, 42)

    @Test fun detailDoesNotFetchAPaperOrAResult() = runTest {
        val api = LmsClassroomApi(
            get = { path ->
                assertEquals("api/classroom-exams/12", path)
                Json.parseToJsonElement(
                    """{
                        "id":12,"course_id":7,"type":"classroom","title":"第一节","status":"start",
                        "start_at":"2026-05-01T00:00:00Z","is_timed":true,"duration":120,
                        "is_quiz_control_by_subject":true,"subjects_count":3
                    }""",
                )
            },
            userId = { fail("打开详情不应请求个人结果") },
        )
        assertEquals(
            LmsClassroomQuizDetail(
                title = "第一节", status = "进行中", startAt = "2026-05-01T00:00:00Z",
                subjectCount = 3, timed = true, durationSeconds = 120, controlledBySubject = true,
            ),
            api.classroomQuizDetail(7, 12),
        )
        assertFailsWith<IllegalArgumentException> { api.classroomQuizDetail(0, 12) }
        assertFailsWith<IllegalArgumentException> { api.classroomQuizResult(7, -1) }
    }

    @Test fun onlyPublishedStatusAndTimingAreUsed() {
        val item = parseClassroomItems(Json.parseToJsonElement("""[{"id":12,"type":"classroom_exam"}]"""), 7).single()
        assertEquals("随堂测试", item.title)
        assertEquals(LmsClassroomAction("classroom_exam", 12), item.action)
        assertEquals("未开始", detail("""{"id":12,"status":"none"}""").status)
        assertEquals("已结束", detail("""{"id":12,"status":"finish"}""").status)
        val quiz = detail("""{"id":12,"title":"测试","is_timed":false,"duration":600,"is_in_progress":false}""")
        assertNull(quiz.durationSeconds)
        assertNull(quiz.status)
        for (body in listOf("""{"id":13,"title":"测试"}""", """{"id":12,"course_id":8,"title":"测试"}""",
            """{"id":12,"type":"vote","title":"投票"}""", """{"id":12}""")) {
            assertFailsWith<IllegalStateException> { detail(body) }
        }
    }

    @Test fun resultCountsOnlyMyAnsweredSubjectsWithoutExposingThePaper() {
        val record = result(
            """{
                "id":5,"examinee_id":42,"score":"0","submission_data":{"subjects":[
                    {"subject_id":1,"answer_option_ids":[11]},{"subject_id":1,"answer":"重复"},
                    {"subject_id":2,"answers":[{"content":"文本"}]},{"subject_id":3,"attachments":[{"id":2}]},
                    {"subject_id":4,"answer":"文字"},{"subject_id":5,"answer_option_ids":[],"answer":""}
                ]},
                "subjects_data":{"subjects":[{"id":7,"description":"题干"}]},"correct_answers_data":{"correct_answers":[1]}
            }""",
        )
        assertEquals(LmsClassroomQuizResult(0.0, 4), record)
        assertEquals(LmsClassroomQuizResult(null, 0), result("""{"examinee_id":42,"submission_data":{"subjects":[]}}"""))
        assertNull(result("null"))
        assertNull(result("{}"))
    }

    @Test fun ambiguousAndForeignResultsAreRejected() = runTest {
        for (body in listOf(
            """{"score":100}""", """{"examinee_id":43,"score":100}""",
            """{"examinee_id":42,"course_id":8,"score":100}""",
            """{"examinee_id":42,"classroom_id":13,"score":100}""",
            """{"examinee_submissions":[{"examinee_id":42,"score":100}]}""",
        )) assertFailsWith<IllegalStateException> { result(body) }
        val api = LmsClassroomApi({ fail("无法确认用户时不应请求个人结果") }, { null })
        assertFailsWith<IllegalStateException> { api.classroomQuizResult(7, 12) }
    }

    @Test fun onlyStudentReadEndpointsAreAddedToTheGateway() {
        assertTrue(LmsPath.isReadPath("/api/classroom-exams/12"))
        assertTrue(LmsPath.isReadPath("/api/classroom/12/result"))
        for (path in listOf("distribute", "submissions", "subject", "submit/3", "result/other")) {
            assertFalse(LmsPath.isReadPath("/api/classroom/12/$path"))
        }
    }
}
