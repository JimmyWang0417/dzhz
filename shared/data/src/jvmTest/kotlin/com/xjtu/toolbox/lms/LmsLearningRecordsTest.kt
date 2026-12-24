package com.xjtu.toolbox.lms

import kotlinx.coroutines.test.runTest
import kotlin.test.*
import kotlinx.serialization.json.Json

/** 本地合成数据，只检查返回值解析，不连接学堂。 */
class LmsLearningRecordsTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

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

    @Test fun onlyMySubmissionIsShownAndZeroScoreIsPreserved() {
        assertNull(parseQuizSubmission(json("""{"submission":null}""")))
        val record = parseQuizSubmission(json("""
            {"submission":{"score":0,"answer":"<p>我的答案</p>","correct_answer":"不展示"}}
        """))
        assertEquals(LmsQuizSubmission(score = 0.0, answer = "我的答案"), record)
        assertFailsWith<IllegalStateException> { parseQuizSubmission(json("""{"correct_answer":"不展示"}""")) }
    }

    @Test fun unplayedRangesAreSortedAndInvalidRangesSkipped() {
        val segments = parseUnplayedSegments(json("""
            {"unplayed_segments":[[120,180],{"start_time":0,"end_time":60},[15,5],[-1,3],[120,180]]}
        """))
        assertEquals(listOf(LmsUnplayedSegment(0, 60), LmsUnplayedSegment(120, 180)), segments)
        assertEquals(emptyList(), parseUnplayedSegments(json("""{"segments":[]}""")))
    }

    @Test fun malformedRecordsNeverReportNoWorkRemaining() {
        assertFailsWith<IllegalStateException> { parseUnplayedSegments(json("""{"error":"bad response"}""")) }
        assertFailsWith<IllegalStateException> { parseUnplayedSegments(json("[[40,0]]")) }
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
