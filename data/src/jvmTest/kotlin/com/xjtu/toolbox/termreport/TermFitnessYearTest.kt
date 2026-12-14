package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.fitness.FitnessYear
import kotlin.test.Test
import kotlin.test.assertEquals

class TermFitnessYearTest {
    @Test
    fun selectedTermUsesServiceYearIdEvenWhenLabelDoesNotContainYear() {
        val selected = FitnessYear("2024-2025", "本科体测", false)
        val newest = FitnessYear("2025", "2025-2026学年", true)
        assertEquals(listOf(selected), matchingTermFitnessYears(listOf(newest, selected, selected), "2024-2025-2"))
    }

    @Test
    fun opaqueYearIdsFallBackToLabelAndKeepOriginalIds() {
        val range = FitnessYear("id-42", "2025 — 2026 学年", true)
        val single = FitnessYear("id-43", "2025年秋季体测", false)
        val next = FitnessYear("id-44", "2026年秋季体测", false)
        val years = listOf(range, single, next)
        assertEquals(listOf(range, single), matchingTermFitnessYears(years, "2025-2026-1"))
        assertEquals(emptyList(), matchingTermFitnessYears(years, "2025-2026-3"))
    }

    @Test
    fun explicitServiceYearPreventsSelectingAdjacentYearUnderStaleLabel() {
        val wrongYear = FitnessYear("2026-2027", "2025-2026学年", true)
        assertEquals(emptyList(), matchingTermFitnessYears(listOf(wrongYear), "2025-2026-2"))
    }
}
