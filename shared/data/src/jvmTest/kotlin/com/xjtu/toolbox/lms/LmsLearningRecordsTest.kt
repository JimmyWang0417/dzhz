package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.LmsSession
import java.io.IOException
import kotlin.test.*
import kotlinx.serialization.json.Json

/** 本地合成数据，只检查返回值解析，不连接学堂。 */
class LmsLearningRecordsTest {
    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test fun recentCoursesKeepVisitOrderAndCourseIds() {
        val courses = LmsApi(LmsSession()).parseRecentCourses(json("""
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
        assertFailsWith<IOException> { parseQuizSubmission(json("""{"correct_answer":"不展示"}""")) }
    }

    @Test fun unplayedRangesAreSortedAndInvalidRangesSkipped() {
        val segments = parseUnplayedSegments(json("""
            {"unplayed_segments":[[120,180],{"start_time":0,"end_time":60},[15,5],[-1,3],[120,180]]}
        """))
        assertEquals(listOf(LmsUnplayedSegment(0, 60), LmsUnplayedSegment(120, 180)), segments)
        assertEquals(emptyList(), parseUnplayedSegments(json("""{"segments":[]}""")))
    }

    @Test fun malformedRecordsNeverReportNoWorkRemaining() {
        assertFailsWith<IOException> { parseUnplayedSegments(json("""{"error":"bad response"}""")) }
        assertFailsWith<IOException> { parseUnplayedSegments(json("[[40,0]]")) }
        assertFailsWith<IOException> { parseCoursewareQuizzes(json("""{"quizzes":[{"id":0}]}""")) }
        assertFailsWith<IOException> { LmsApi(LmsSession()).parseRecentCourses(json("[{}]")) }
    }
}
