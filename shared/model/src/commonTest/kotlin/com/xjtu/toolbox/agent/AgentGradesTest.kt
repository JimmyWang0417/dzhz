package com.xjtu.toolbox.agent

import com.xjtu.toolbox.score.ReportedGrade
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentGradesTest {
    private val first = ReportedGrade("数学", 2.0, "90", 4.0, "2024-2025-1")
    private val second = ReportedGrade("英语", 1.0, "75", 2.0, "2024-2025-2")

    @Test fun exactTermWinsOverSubstringAndDoesNotAddSectionHeading() {
        val match = first.copy(term = "2024-2025")
        val result = agentGrades(listOf(first, second, match), "2024-2025")
        assertEquals(listOf(match), result.widget?.grades)
        assertEquals(
            "1 门｜总学分 2.0｜加权 GPA 4.000｜加权均分 90.00（仅数值成绩）\n数学｜90｜2.0 学分｜绩点 4.00\n",
            result.text,
        )
    }

    @Test fun yearFragmentPreservesWidgetOrderAndPrintsNewestTermFirst() {
        val result = agentGrades(listOf(first, second, first.copy(term = "2023-2024-1")), "2024-2025")
        assertEquals(listOf(first, second), result.widget?.grades)
        assertEquals(
            "2 门｜总学分 3.0｜加权 GPA 3.333｜加权均分 85.00（仅数值成绩）\n" +
                "【2024-2025-2｜1 门】\n英语｜75｜1.0 学分｜绩点 2.00\n" +
                "【2024-2025-1｜1 门】\n数学｜90｜2.0 学分｜绩点 4.00\n",
            result.text,
        )
    }

    @Test fun allTermsUseDifferentDenominatorsForGpaAndNumericAverage() {
        val rows = listOf(
            first,
            ReportedGrade("写作", 2.0, "良好", 3.0, first.term),
            ReportedGrade("实践", 1.0, "通过", null, first.term),
            ReportedGrade("旁听", 0.0, "20"),
        )
        val result = agentGrades(rows, null)
        val widget = assertNotNull(result.widget)
        assertEquals(4.0, widget.totalPoints)
        assertEquals(3.5, widget.gpa)
        assertTrue(result.text.startsWith("4 门｜总学分 5.0｜加权 GPA 3.500｜加权均分 90.00（仅数值成绩）｜不计入 GPA 2 门\n"))
        assertTrue(result.text.endsWith("【学期不明｜1 门】\n旁听｜20｜0.0 学分\n"))
    }

    @Test fun decimalTiesMatchApkForCreditAverageAndGpa() {
        val row = first.copy(coursePoint = 2.25, score = "80.125", gpa = 3.0625)
        assertEquals(
            "1 门｜总学分 2.3｜加权 GPA 3.063｜加权均分 80.13（仅数值成绩）\n数学｜80.125｜2.25 学分｜绩点 3.06\n",
            agentGrades(listOf(row), row.term).text,
        )
        // 1.005 * 100 falls just below 100.5 in binary floating point.
        assertTrue(agentGrades(listOf(first.copy(gpa = 1.005)), first.term).text.endsWith("｜绩点 1.01\n"))
        assertTrue(agentGrades(listOf(first.copy(gpa = 3.995)), first.term).text.endsWith("｜绩点 4.00\n"))
    }

    @Test fun missingTermReturnsSortedDistinctOptionsAndNoWidget() {
        val result = agentGrades(listOf(first, first, second, ReportedGrade()), "none")
        assertNull(result.widget)
        assertEquals(ToolReply.notFound("term", "none", listOf(second.term, first.term)), result.text)
        assertEquals(AgentGradesResult(ToolReply.empty("grades")), agentGrades(emptyList(), null))
    }

    @Test fun noTruncationOrFabricatedAveragesForPassFailCourses() {
        val rows = List(60) { ReportedGrade("活动$it", 1.0, "通过", term = first.term) }
        val result = agentGrades(rows, null)
        val widget = assertNotNull(result.widget)
        assertEquals(rows, widget.grades)
        assertNull(widget.gpa)
        assertFalse("加权" in result.text)
        assertTrue(result.text.endsWith("活动59｜通过｜1.0 学分\n"))
    }
}
