package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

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
        val single = FitnessYear("id-43", "2025年体测", false)
        val next = FitnessYear("id-44", "2026年体测", false)
        val years = listOf(range, single, next)
        assertEquals(listOf(range, single), matchingTermFitnessYears(years, "2025-2026-1"))
        assertEquals(emptyList(), matchingTermFitnessYears(years, "2025-2026-3"))
    }

    @Test
    fun explicitServiceYearPreventsSelectingAdjacentYearUnderStaleLabel() {
        val wrongYear = FitnessYear("2026-2027", "2025-2026学年", true)
        assertEquals(emptyList(), matchingTermFitnessYears(listOf(wrongYear), "2025-2026-2"))
    }

    /** 往年按学年标、今年起按学期标，混在一张列表里（2026-12 真机所见）。 */
    @Test
    fun semesterLabelsBelongToTheirOwnTermAndYearLabelsToBoth() {
        val fall = FitnessYear("2026", "2026-2027第一学期", true)
        val spring = FitnessYear("2026-2", "2026-2027第二学期", false)
        val history = FitnessYear("2025", "2025学年", false)
        val years = listOf(fall, spring, history)
        assertEquals(listOf(fall), matchingTermFitnessYears(years, "2026-2027-1"))
        assertEquals(listOf(spring), matchingTermFitnessYears(years, "2026-2027-2"))
        assertEquals(listOf(history), matchingTermFitnessYears(years, "2025-2026-1"))
        assertEquals(listOf(history), matchingTermFitnessYears(years, "2025-2026-2"))
    }

    @Test
    fun semesterEntryIsTriedBeforeSharedYearEntry() {
        val year = FitnessYear("y1", "2026-2027学年", false)
        val term = FitnessYear("t2", "2026-2027第二学期", false)
        assertEquals(listOf(term, year), matchingTermFitnessYears(listOf(year, term), "2026-2027-2"))
    }

    /** 首页那份换到新学年以后，借到过的历史学期还读得到。 */
    @Test
    fun borrowedHomeFitnessIsKeptForTheTerm() {
        val env = FakeEnv(HomeStat("63.30", "2025学年 · 及格"))
        assertEquals("63.30 · 2025学年 · 及格", termFitness(env, null, "2025-2026-2"))
        env.home = HomeStat("50.70", "2026-2027第一学期 · 不及格")
        assertEquals("63.30 · 2025学年 · 及格", termFitness(env, null, "2025-2026-2"))
        assertNull(termFitness(env, null, "2026-2027-2"))
        assertNull(termFitness(env, null, "2025-2026-3"))
    }

    private class FakeEnv(var home: HomeStat?) : TermReportEnv {
        private val store = object : ScheduleCacheStore {
            val map = HashMap<String, String>()
            override fun readJson(key: String, ttlMs: Long) = map[key]
            override fun writeJson(key: String, json: String) { map[key] = json }
            override fun readJsonStale(key: String) = map[key]
            override fun dropJson(key: String) { map.remove(key) }
            override fun ageMsOfJson(key: String): Long? = if (key in map) 0L else null
        }
        override fun cache(account: String?): ScheduleCacheStore = store
        override fun reports(account: String?): ReportFiles = error("用不到")
        override suspend fun customCourseCount(account: String?, termCode: String) = 0
        override fun fitness(account: String?) = home
        override fun saveFitness(stat: HomeStat, account: String?) { home = stat }
        override fun installDate(): LocalDate? = null
        override fun majorHistory(account: String?): List<TermMajorRecord> = emptyList()
        override suspend fun cardSnapshot(account: String?): CampusCardSnapshot? = null
        override suspend fun jwxt() = null
        override suspend fun cacheSchedule(jwxt: com.xjtu.toolbox.schedule.JwxtScheduleSource, cache: com.xjtu.toolbox.schedule.ScheduleCacheStore, termCode: String, isCurrent: () -> Boolean) = Unit
        override suspend fun attendance() = null
        override suspend fun scores() = null
        override suspend fun campusCard() = null
        override suspend fun fitnessSource() = null
    }
}
