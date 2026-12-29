package com.xjtu.toolbox.lms

import kotlinx.coroutines.test.runTest
import kotlin.test.*
import kotlinx.serialization.json.Json

/** 本地合成数据，只检查返回值解析，不连接学堂。 */
class LmsLearningRecordsTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test fun recentCoursesUseVisitedCoursesFromTheSite() {
        val courses = parseRecentCourses(json("""
            {"visited_courses":[{"id":7,"name":"数学","course_code":"M1"},
                {"id":2,"name":"数学","course_code":"M2"},{"id":7,"name":"数学"}]}
        """))
        assertEquals(listOf(7, 2), courses.map { it.id })
        assertEquals(listOf("M1", "M2"), courses.map { it.courseCode })
        assertTrue(parseRecentCourses(json("""{"visited_courses":[]}""")).isEmpty())
    }

    @Test fun recentCoursesKeepVisitOrderAndCourseIds() {
        val courses = parseRecentCourses(json("""
            {"courses":[{"id":8,"course_id":6,"course_name":"物理"},
                {"course":{"id":2,"name":"数学","course_code":"M2"}},{"id":6,"name":"物理"}]}
        """))
        assertEquals(listOf(6, 2), courses.map { it.id })
        assertEquals("物理", courses.first().name)
        assertEquals("M2", courses.last().courseCode)
    }

    @Test fun quizIndexUsesQuizIdAndKeepsZeroTime() {
        val quizzes = parseCoursewareQuizzes(json("""
            {"quizzes":[{"quiz_id":12,"id":2,"title":"<b>复习</b>","time_point":0},{"id":9}]}
        """))
        assertEquals(listOf(LmsCoursewareQuiz(12, "复习", 0), LmsCoursewareQuiz(9, "")), quizzes)
        assertEquals(emptyList(), parseCoursewareQuizzes(json("[]")))
    }

    @Test fun materialQuizIndexKeepsTheFileReferenceAndSubmissionState() {
        val quizzes = parseCoursewareQuizzes(json("""
            [{"id":12,"subjects_count":4,"upload_reference_id":"91","has_submission":false,"submitted_times":0},
             {"id":13,"subjects_count":1,"upload_reference_id":93,"has_submission":true,"submitted_times":2}]
        """))
        assertEquals(LmsCoursewareQuiz(12, "", uploadReferenceId = 91, subjectCount = 4,
            submittedTimes = 0, hasSubmission = false), quizzes.first())
        assertEquals(2, quizzes.last().submittedTimes)
        assertTrue(quizzes.last().hasSubmission == true)
    }

    @Test fun onlyMySubmissionIsShownAndZeroScoreIsPreserved() {
        assertNull(parseQuizSubmission(json("""{"submission":null}""")))
        assertNull(parseQuizSubmission(json("""{"submit_times":2,"submission":{"id":0,"submitted_times":0}}""")))
        val record = parseQuizSubmission(json("""
            {"submission":{"score":0,"answer":"<p>我的答案</p>","correct_answer":"不展示"}}
        """))
        assertEquals(LmsQuizSubmission(score = 0.0, answer = "我的答案"), record)
        assertFailsWith<IllegalStateException> { parseQuizSubmission(json("""{"correct_answer":"不展示"}""")) }
    }

    private val submission = json("""
        {"submit_times":3,"submission":{"id":31,"submitted_times":2,"submission_data":{"subjects_answers":[
            {"subject_id":21,"answer_option_ids":[2,3]},
            {"subject_id":22,"answers":[{"content":"B","sort":2},{"content":"<p>A</p>","sort":1}]}
        ]}}}
    """)

    @Test fun coursewareAnswersAreMatchedToTheStudentsSelectionsOnly() = runTest {
        val requests = mutableListOf<String>()
        val api = LmsLearningRecordsApi { path ->
            requests += path
            when (path) {
                "api/courseware-quiz/quiz/7/my-submission" -> submission
                "api/courseware-quiz/quiz/7/subjects" -> json("""
                    {"subjects":[{"id":22,"options":[{"id":2,"content":"别的题"}]},
                        {"id":21,"answer_explanation":"不显示","options":[
                            {"id":1,"is_answer":true,"content":"未选择"},
                            {"id":2,"content":"<b>甲</b>"},{"id":3,"content":"乙"}]}]}
                """)
                else -> fail("意外请求 $path")
            }
        }
        val result = assertNotNull(api.quizSubmission(7, false))
        assertEquals(2, result.submittedTimes)
        assertEquals(3, result.submitLimit)
        assertEquals(listOf("第 1 题 · A、B", "第 2 题 · 甲、乙"), result.subjectAnswers)
        assertEquals(2, requests.size)
        assertTrue(requests.all { LmsPath.isReadPath("/$it") })
        assertFalse(LmsPath.isReadPath("/api/courseware-quiz/quiz/7/submissions"))
        assertFalse(LmsPath.isReadPath("/api/courseware-quiz/quiz/7/subjects/extra"))
    }

    @Test fun textOnlySubmissionNeedsNoSubjectLookup() = runTest {
        val api = LmsLearningRecordsApi { path ->
            assertEquals("api/courseware-quiz/quiz/7/my-submission", path)
            json("""{"submission":{"id":31,"submission_data":{"subjects_answers":[
                {"subject_id":22,"answers":[{"content":"<p>文字</p>"}]}]}}}""")
        }
        assertEquals(listOf("文字"), api.quizSubmission(7, false)?.subjectAnswers)
    }

    @Test fun partialSubjectListDoesNotRenumberMissingQuestions() {
        val result = assertNotNull(parseQuizSubmission(submission, json("""{"subjects":[null,{"id":22}]}""")))
        assertEquals(listOf("第 2 题 · A、B", "已选 2 项（选项内容暂不可用）"), result.subjectAnswers)
    }

    @Test fun optionLookupFailureKeepsOtherAnswersAndCancellationPropagates() = runTest {
        val api = LmsLearningRecordsApi { if (it.endsWith("/subjects")) error("暂时不可用") else submission }
        val result = assertNotNull(api.quizSubmission(7, false))
        assertEquals(listOf("已选 2 项（选项内容暂不可用）", "A、B"), result.subjectAnswers)
        val cancelled = LmsLearningRecordsApi {
            if (it.endsWith("/subjects")) throw kotlin.coroutines.cancellation.CancellationException()
            submission
        }
        assertFailsWith<kotlin.coroutines.cancellation.CancellationException> { cancelled.quizSubmission(7, false) }
    }

    @Test fun unplayedRangesAreSortedAndInvalidRangesSkipped() {
        val segments = parseUnplayedSegments(json("""
            {"unplayed_segments":[[120,180],{"start_time":0,"end_time":60},[15,5],[-1,3],[120,180]]}
        """))
        assertEquals(listOf(LmsUnplayedSegment(0, 60), LmsUnplayedSegment(120, 180)), segments)
        assertEquals(emptyList(), parseUnplayedSegments(json("""{"segments":[]}""")))
        assertEquals(listOf(LmsUnplayedSegment(0, 1), LmsUnplayedSegment(7, 9)),
            parseUnplayedSegments(json("""{"segments":[[0,0.2],[7.5,8.1]]}""")))
    }

    @Test fun timeAliasesAreUsedWhenPrimarySegmentFieldsAreNullOrAbsent() {
        val data = json("""{"segments":[
            {"start":null,"end":null,"start_time":7,"end_time":9},
            {"start_time":10,"end_time":12}
        ]}""")
        assertEquals(listOf(LmsUnplayedSegment(7, 9), LmsUnplayedSegment(10, 12)), parseUnplayedSegments(data))
    }

    @Test fun malformedRecordsNeverReportNoWorkRemaining() {
        assertFailsWith<IllegalStateException> { parseUnplayedSegments(json("""{"error":"bad response"}""")) }
        assertFailsWith<IllegalStateException> { parseUnplayedSegments(json("[[40,0]]")) }
        assertFailsWith<IllegalStateException> { parseUnplayedSegments(json("""{"segments":[[1,1e99]]}""")) }
        assertFailsWith<IllegalStateException> { parseCoursewareQuizzes(json("\"服务器错误\"")) }
        assertFailsWith<IllegalStateException> { parseCoursewareQuizzes(json("""{"quizzes":[{"id":0}]}""")) }
        assertFailsWith<IllegalStateException> { parseRecentCourses(json("[{}]")) }
    }

    @Test fun onlyFixedReadEndpointsAreRequested() = runTest {
        val requests = mutableListOf<String>()
        val api = LmsLearningRecordsApi {
            requests += it
            json(if (it.endsWith("/my-submission")) "null" else "[]")
        }
        assertTrue(api.recentCourses().isEmpty())
        assertTrue(api.coursewareQuizzes(7, false).isEmpty())
        assertTrue(api.coursewareQuizzes(7, true).isEmpty())
        assertNull(api.quizSubmission(8, false))
        assertNull(api.quizSubmission(8, true))
        assertTrue(api.unplayedSegments(7).isEmpty())
        assertFailsWith<IllegalArgumentException> { api.quizSubmission(0, true) }
        assertEquals(listOf(
            "api/user/recently-visited-courses",
            "api/courseware-quiz/activity/7/quizzes",
            "api/courseware-quiz/online-video/7/quizzes",
            "api/courseware-quiz/quiz/8/my-submission",
            "api/courseware-quiz/online-video/quiz/8/my-submission",
            "api/online-videos/7/unplayed-segments",
        ), requests)
    }
}
