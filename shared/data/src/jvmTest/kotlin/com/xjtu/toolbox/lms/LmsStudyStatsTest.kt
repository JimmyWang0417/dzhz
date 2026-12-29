package com.xjtu.toolbox.lms

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.*

/** 只使用合成响应，不发起登录或网络请求。 */
class LmsStudyStatsTest {
    private fun stats(body: String) = parseLmsStudyStats(Json.parseToJsonElement(body))
    private fun completeness(body: String) = parseMyCompleteness(Json.parseToJsonElement(body))

    @Test fun schoolPercentagesAndCourseAveragesStaySeparate() {
        val result = stats(
            """{
                "study_completeness":80,"avg_study_completeness":65.5,"student_count":42,
                "student_stats":{
                    "attendance":100,"homework_percentage":0.5,"forum_percentage":0,
                    "interaction_percentage":62,"exam_percentage":"75%"
                },
                "course_avg":{
                    "attendance":99,"homework_percentage":33.3,"forum_percentage":5,
                    "interaction_percentage":60,"exam_percentage":70
                }
            }""",
        )
        assertEquals("80%", result.completeness)
        assertEquals("65.5%", result.courseAverage)
        assertEquals(42, result.studentCount)
        assertEquals(LmsStudyRatios("100%", "0.5%", "0%", "62%", "75%"), result.student)
        assertEquals(LmsStudyRatios("99%", "33.3%", "5%", "60%", "70%"), result.course)
    }

    @Test fun missingMetricsDoNotInheritTheAverageOrTurnIntoZero() {
        val result = stats(
            """{"data":{"study_completeness":null,"student_stats":{"homework_percentage":null},
                "course_avg":{"homework_percentage":0,"exam_percentage":"70％"}}}""",
        )
        assertNull(result.completeness)
        assertEquals(LmsStudyRatios(), result.student)
        assertEquals(LmsStudyRatios(homework = "0%", exam = "70％"), result.course)
    }

    @Test fun courseProgressUsesPublishedPercentageAndActivityTotalsIndependently() {
        assertEquals("100%", completeness("""{"study_completeness":100}"""))
        assertEquals(
            "55% · 2/4 项",
            completeness("""{"study_completeness":55,"completed_result":{"total_activities":4,"total_completed":2}}"""),
        )
        assertEquals("0/3 项", completeness("""{"completed_result":{"total_activities":3,"total_completed":0}}"""))
        assertEquals("暂无活动", completeness("""{"completed_result":{"total_activities":0,"total_completed":0}}"""))
        assertEquals(
            "0%",
            completeness("""{"data":{"study_completeness":0,"completed_result":{"total_activities":1,"total_completed":2}}}"""),
        )
    }

    @Test fun rawRatiosAndExplicitPercentagesKeepTheirUnits() {
        assertEquals(
            LmsStudyStats("0.80", "70.0", 53, student = LmsStudyRatios(homework = "90%", exam = "1")),
            stats("""{"completeness":0.80,"homework_ratio":"90%","exam_ratio":1,"course_average":"70.0","student_count":53}"""),
        )
    }

    @Test fun studentAndCourseFieldsStaySeparate() {
        val result = stats("""{"data":{"student":{"completeness":"0.50","exam_ratio":0},"course":{"average_completeness":"68％","student_count":"12"}}}""")
        assertEquals(LmsStudyStats("0.50", "68％", 12, student = LmsStudyRatios(exam = "0")), result)
        assertEquals(LmsStudyStats(completeness = "0"), stats("""{"completeness":0}"""))
    }

    @Test fun personalCompletenessSupportsDirectAndWrappedValues() {
        assertEquals("0.4", completeness("0.4"))
        assertEquals("40", completeness("""{"my_completeness":40}"""))
        assertEquals("40%", completeness("""{"data":{"completeness":"40%"}}"""))
    }

    @Test fun unrecognizedResponsesNeverBecomeZeroProgress() {
        for (input in listOf("null", "[]", """{"error":"登录失效"}""", """{"completeness":false}""",
            """{"study_completeness":-1,"student_stats":{"exam_percentage":"NaN"}}""",
            """{"study_completeness":null,"completed_result":{"total_activities":2,"total_completed":-1}}""",
            """{"study_completeness":"45％%"}""",
            """{"student_count":-1,"completeness":"NaN"}""", """{"completeness":"<html>"}""")) {
            assertFailsWith<UnknownStudyStats> { stats(input) }
            assertFailsWith<UnknownStudyStats> { completeness(input) }
        }
    }

    @Test fun statsUseVerifiedUserAndFixedReadPaths() = runTest {
        val paths = mutableListOf<String>()
        var user: Int? = 42
        val api = LmsStudyStatsApi(get = { path ->
            paths += path
            Json.parseToJsonElement(if (path.startsWith("api/stat/")) """{"completeness":"50%"}""" else "0.5")
        }, userId = { user })
        assertEquals("50%", api.studentStats(7).completeness)
        user = null
        assertFailsWith<IllegalStateException> { api.studentStats(7) }
        assertFailsWith<IllegalArgumentException> { api.myCompleteness(0) }
        assertEquals("0.5", api.myCompleteness(7))
        assertEquals(listOf("api/stat/students/42/courses/7", "api/course/7/my-completeness"), paths)
    }

    @Test fun oneEndpointFailingDoesNotBlockTheOther() = runTest {
        val api = LmsStudyStatsApi(get = { path ->
            check(path.endsWith("/my-completeness"))
            Json.parseToJsonElement("1")
        }, userId = { 42 })
        assertFailsWith<IllegalStateException> { api.studentStats(7) }
        assertEquals("1", api.myCompleteness(7))
    }

}
