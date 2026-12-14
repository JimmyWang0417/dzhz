package com.xjtu.toolbox.util

import kotlin.test.Test
import kotlin.test.assertEquals

class TermYearsTest {
    @Test
    fun academicStartYearReadsCommonForms() {
        assertEquals(2025, TermYears.academicStartYear("2025-2026-1"))
        assertEquals(2025, TermYears.academicStartYear("2025-2026学年第二学期"))
        assertEquals(2025, TermYears.academicStartYear("2026春"))
        assertEquals(2025, TermYears.academicStartYear("2025秋"))
        assertEquals(null, TermYears.academicStartYear("本学期"))
    }

    @Test
    fun keepsOnlyTermsSinceEnrollment() {
        val terms = listOf("2026-2027-1", "2025-2026-2", "2024-2025-1", "未知")
        assertEquals(listOf("2026-2027-1", "2025-2026-2", "未知"), TermYears.sinceEnroll(terms, 2025) { it })
        assertEquals(terms, TermYears.sinceEnroll(terms, null) { it })
    }
}
