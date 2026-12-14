package com.xjtu.toolbox.lms

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.datetime.LocalDate

class LmsAgentTextTest {
    private fun course(id: Int, name: String, start: String, end: String? = null) =
        LmsCourseSummary(id = id, name = name, startDate = start, endDate = end)

    private val courses = listOf(
        course(1, "大学物理", "2025-09-08", "2026-01-18"),
        course(2, "大学物理", "2026-09-14", "2027-01-17"),
        course(3, "大学物理实验", "2026-09-14", "2027-01-17"),
        course(4, "高等数学", "2026-03-02", "2026-07-05"),
    )

    @Test fun sameNameAcrossTermsTakesTheNewest() {
        val m = assertIs<LmsCourseMatch.Found>(matchLmsCourse(courses, "大学物理", null))
        assertEquals(2, m.course.id)
        assertEquals(listOf(1), m.others.map { it.id })
    }

    @Test fun differentNamesAreAmbiguous() {
        val m = assertIs<LmsCourseMatch.Ambiguous>(matchLmsCourse(courses, "物理", null))
        assertEquals(setOf(1, 2, 3), m.candidates.map { it.id }.toSet())
    }

    @Test fun idWins() {
        assertEquals(1, assertIs<LmsCourseMatch.Found>(matchLmsCourse(courses, "高等数学", 1)).course.id)
        assertIs<LmsCourseMatch.NotFound>(matchLmsCourse(courses, null, 99))
    }

    @Test fun termsNewestFirstWithProgress() {
        val terms = lmsTerms(courses)
        assertEquals(listOf("2026-2027 秋", "2025-2026 春", "2025-2026 秋"), terms.map { it.label })
        val fall = terms.first()
        assertEquals("进行中", fall.progress(LocalDate(2026, 12, 7)))
        // 寒假里：学期标签还是秋季，但已结课
        assertEquals("已结课", fall.progress(LocalDate(2027, 1, 25)))
        assertEquals("未开课", fall.progress(LocalDate(2026, 9, 1)))
    }

    @Test fun utcBecomesBeijingTime() {
        assertEquals("2026-12-12 23:59", lmsAgentTime("2026-12-12T15:59:00Z"))
        assertEquals(null, lmsAgentTime("  "))
    }

    @Test fun examAndQuestionnaireHaveDeadlines() {
        assertEquals("截止 2026-12-12 23:59", LmsActivity(type = LmsActivityType.EXAM, endTime = "2026-12-12T15:59:00Z").agentTimeText())
        assertEquals("结束 2026-12-12 23:59", LmsActivity(type = LmsActivityType.LESSON, endTime = "2026-12-12T15:59:00Z").agentTimeText())
        // 作业以 deadline 为准
        assertEquals(
            "截止 2026-12-20 23:59",
            LmsActivity(type = LmsActivityType.HOMEWORK, endTime = "2026-12-12T15:59:00Z", deadline = "2026-12-20T15:59:00Z").agentTimeText(),
        )
    }
}
