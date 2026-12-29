package com.xjtu.toolbox.degree

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DegreeTermsTest {
    private fun group(id: String, parent: String = "-1") = buildJsonObject {
        put("KZH", id)
        put("FKZH", parent)
        put("KZM", id)
    }

    private fun course(code: String, node: String, term: String?, field: String = "JHXNXQDM") = buildJsonObject {
        put("KCH", code)
        put("KCM", code)
        put("KZH", node)
        put("XF", 2.5)
        if (term != null) put(field, term)
    }

    private val raw = DegreeRaw(
        planCode = "mine", planName = "plan", required = 10.0, notes = "",
        groups = listOf(group("root"), group("core", "root"), group("elective", "root")),
        courses = listOf(
            course("A", "core", "10"), course("B", "elective", " 2 ", "XNXQ"),
            course("C", "root", "1"), course("D", "core", null), course("E", "elective", " "),
            course("B", "core", "2"),
        ),
        report = null,
        grades = listOf(
            DegreeGrade("A", "A", 2.5, "92", true, 4.0, "2026-2027-1"),
            DegreeGrade("C", "C", 2.5, "50", false, 0.0, "2025-2026-1"),
            DegreeGrade("D", "D", 2.5, "80", true, 3.0, "2025-2026-2"),
            DegreeGrade("F", "F", 2.5, "90", true, 4.0, "2025-2026-2"),
        ),
        currentCourses = listOf(DegreeCurrentCourse("B", "B", "2026-2027-2")),
    )

    @Test
    fun groupsByPlanNotByActualTermAndKeepsStatusAcrossNestedModules() {
        val progress = DegreeBuilder.build(raw)
        val terms = progress.plannedTerms()
        assertEquals(listOf("1", "2", "10", null), terms.map { it.plannedTerm })
        assertEquals(listOf(listOf("C"), listOf("B"), listOf("A"), listOf("D", "E")),
            terms.map { group -> group.rows.map { it.course.code } })
        assertEquals(listOf(0, 0, 1, 1), terms.map { it.passed })
        assertEquals(listOf(2.5, 2.5, 2.5, 5.0), terms.map { it.credits })
        assertEquals(
            listOf(DegreeCourseStatus.FAILED, DegreeCourseStatus.IN_PROGRESS, DegreeCourseStatus.PASSED,
                DegreeCourseStatus.PASSED, DegreeCourseStatus.NOT_TAKEN),
            terms.flatMap { term -> term.rows.map { it.course.status } },
        )
        assertEquals("F", progress.unplaced.single().code)
    }

    @Test
    fun unplannedManualCreditKeepsItsOriginalModuleForReassignment() {
        val progress = DegreeBuilder.build(raw, mapOf("F" to "core"))
        val assigned = progress.plannedTerms().single { it.plannedTerm == null }.rows.single { it.course.code == "F" }
        assertTrue(assigned.course.userConfirmed)
        assertEquals("core", assigned.nodeId)
        assertEquals(DegreeCourseStatus.PASSED, assigned.course.status)
    }

    @Test
    fun noCourseRowsDoNotCreateAnEmptySemester() {
        val plan = raw.copy(courses = emptyList(), grades = emptyList(), currentCourses = emptyList())
        assertTrue(DegreeBuilder.build(plan).plannedTerms().isEmpty())
    }
}
