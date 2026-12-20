package com.xjtu.toolbox.lms

import kotlinx.serialization.json.Json
import kotlin.test.*

/** 只使用合成响应，不发起登录或网络请求。 */
class LmsStudyStatsTest {
    private fun stats(body: String) = parseLmsStudyStats(Json.parseToJsonElement(body))
    private fun completeness(body: String) = parseMyCompleteness(Json.parseToJsonElement(body))

    @Test fun rawRatiosAndExplicitPercentagesKeepTheirUnits() {
        assertEquals(
            LmsStudyStats("0.80", "90%", "1", "70.0", 53),
            stats("""{"completeness":0.80,"homework_ratio":"90%","exam_ratio":1,"course_average":"70.0","student_count":53}"""),
        )
    }

    @Test fun studentAndCourseFieldsStaySeparate() {
        val result = stats("""{"data":{"student":{"completeness":"0.50","exam_ratio":0},"course":{"average_completeness":"68％","student_count":"12"}}}""")
        assertEquals(LmsStudyStats("0.50", null, "0", "68％", 12), result)
        assertEquals(LmsStudyStats(completeness = "0"), stats("""{"completeness":0}"""))
    }

    @Test fun personalCompletenessSupportsDirectAndWrappedValues() {
        assertEquals("0.4", completeness("0.4"))
        assertEquals("40", completeness("""{"my_completeness":40}"""))
        assertEquals("40%", completeness("""{"data":{"completeness":"40%"}}"""))
    }

    @Test fun unrecognizedResponsesNeverBecomeZeroProgress() {
        for (input in listOf("null", "[]", """{"error":"登录失效"}""", """{"completeness":false}""",
            """{"student_count":-1,"completeness":"NaN"}""", """{"completeness":"<html>"}""")) {
            assertFailsWith<UnknownStudyStats> { stats(input) }
            assertFailsWith<UnknownStudyStats> { completeness(input) }
        }
    }
}
