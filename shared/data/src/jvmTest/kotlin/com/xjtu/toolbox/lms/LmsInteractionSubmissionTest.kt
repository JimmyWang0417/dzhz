package com.xjtu.toolbox.lms

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.fail

class LmsInteractionSubmissionTest {
    private suspend fun read(body: String) = readInteractionSubmission(12) { path ->
        assertEquals("api/interaction-activities/12/submission", path)
        Json.parseToJsonElement(body)
    }

    @Test fun onlyMySelectionsFromTheSubmittedSnapshotAreShown() = runTest {
        val result = read(
            """{
                "id":42,"interaction_id":9,"user_id":7,"status":"finished","score":0,"is_valid":true,
                "created_at":"2026-01-01T00:00:00Z","updated_at":"2026-01-02T00:00:00Z",
                "subjects_data":{"subjects":[
                    {"id":1,"description":"<p>选择质数</p>","options":[
                        {"id":10,"content":"<em>2</em>"},{"id":11,"content":"3"},{"id":12,"content":"4"}
                    ]},
                    {"id":2,"options":[{"id":20,"content":"<img/>"}]}
                ]},
                "submission_data":{"1":[10,12],"2":[20]},
                "correct_answers_data":{"1":{"answer_option_ids":[10,11]}}
            }""",
        )
        assertEquals(
            LmsInteractionSubmission(
                finished = true, valid = true, score = 0.0, recordedAt = "2026-01-02T00:00:00Z",
                answeredCount = 2, subjectCount = 2,
                answers = listOf(LmsInteractionAnswer("选择质数", listOf("2", "4"))),
                answeredSubjectIds = setOf(1, 2),
            ),
            result,
        )
    }

    @Test fun partialAndInvalidRecordsDoNotLookFinished() = runTest {
        val result = assertNotNull(read(
            """{"id":2,"status":"not_finished","is_valid":false,"score":null,
                "created_at":"2026-01-01T00:00:00Z","submission_data":{"1":[],"2":[4]}}""",
        ))
        assertEquals(
            LmsInteractionSubmission(
                finished = false, valid = false, answeredCount = 1,
                recordedAt = "2026-01-01T00:00:00Z", answeredSubjectIds = setOf(2),
            ),
            result,
        )
    }

    @Test fun emptyAndMalformedResponsesAreDistinct() = runTest {
        assertNull(read("null"))
        assertNull(read("{}"))
        assertNull(read("""{"status":"finished","submission_data":{"1":[null]}}""")?.answeredCount)
        for (body in listOf("[]", """{"error":"expired"}""", """{"activity_id":13,"status":"finished"}""")) {
            assertFailsWith<IllegalStateException> { read(body) }
        }
        assertFailsWith<IllegalArgumentException> { readInteractionSubmission(0) { fail("不应请求无效编号") } }
    }

    @Test fun classroomUsesTheBriefInsteadOfReadingAnUnrelatedActivityWithTheSameId() = runTest {
        val reader = LmsActivityReader({ fail("不应请求普通活动") }, { null }, { _, _ -> emptyList() })
        val classroom = LmsActivity(12, 3, LmsActivityType.CLASSROOM, title = "随堂测试")
        assertEquals(classroom, reader.detail(12, classroom))
    }

    @Test fun videoGroupsAndRulesUseActivityDetailsWithoutRequestingQuestionsOrCreatingAnAttempt() = runTest {
        val paths = mutableListOf<String>()
        val reader = LmsActivityReader(
            read = { path ->
                paths += path
                Json.parseToJsonElement(
                    """{
                        "id":12,"course_id":7,"type":"interaction","interaction_activity_attributes":{
                            "answer_limit":"answer_correctly_to_continue","repeat_answer":true,
                            "video_quiz":{"num_of_subjects":3,"subjects_timestamp":{"010203":[8],"000135":[3,4]}}
                        }
                    }""",
                ).jsonObject
            },
            currentUser = { fail("不需要额外查询用户") },
            replays = { _, _ -> fail("不应请求录播地址") },
        )
        val material = assertNotNull(reader.detail(12, null).interactionMaterial)
        assertEquals(listOf("api/activities/12"), paths)
        assertEquals(3, material.subjectCount)
        assertEquals(true, material.requiresCorrectAnswer)
        assertEquals(true, material.repeatAnswer)
        assertEquals(listOf("00:01:35", "01:02:03"), material.groups.map { it.timestamp })
        val record = assertNotNull(read("""{"status":"not_finished","submission_data":{"3":[2],"4":[]}}"""))
        assertEquals(1, material.groups.first().answeredCount(record))
        assertEquals(0, material.groups.last().answeredCount(record))
        assertEquals(0, material.groups.first().answeredCount(null))
        assertNull(material.groups.first().answeredCount(record.copy(valid = false)))
        assertNull(material.groups.first().answeredCount(record.copy(answeredSubjectIds = null)))
    }

    @Test fun unlimitedStillUsesVideoTimestampsAndMalformedGroupsDoNotMisstateProgress() {
        val attributes = Json.parseToJsonElement(
            """{"interaction_activity_attributes":{"answer_limit":"unlimited","repeat_answer":false,
                "video_quiz":{"subjects_timestamp":{
                    "000000":[1,1],"60":[2],"007012":[3],"010199":[4],"010001":[],"010002":[5,null]
                }}}}""",
        ).jsonObject
        val material = assertNotNull(parseInteractionMaterial(attributes))
        assertEquals(false, material.requiresCorrectAnswer)
        assertEquals(false, material.repeatAnswer)
        assertEquals(listOf(LmsInteractionGroup("00:00:00", listOf(1))), material.groups)
        assertNull(parseInteractionMaterial(Json.parseToJsonElement("""{"interaction_activity_attributes":{}}""").jsonObject))
    }
}
