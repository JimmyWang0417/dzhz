package com.xjtu.toolbox.sports

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.fitness.SportsTerm
import com.xjtu.toolbox.schedule.*
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.Assert.*

class SportsScheduleCalendarTest {
    private class Store : ScheduleCacheStore {
        val values = mutableMapOf<String, String>()
        override fun readJson(key: String, ttlMs: Long) = values[key]
        override fun writeJson(key: String, json: String) { values[key] = json }
        override fun readJsonStale(key: String) = values[key]
        override fun dropJson(key: String) { values.remove(key) }
        override fun ageMsOfJson(key: String): Long? = null
    }

    private class Source : JwxtScheduleSource {
        val requested = mutableListOf<String>()
        var onStart: () -> Unit = {}
        override fun termNames() = emptyMap<String, String>()
        override fun termWeeksOf(term: String) = 20
        override suspend fun currentTerm() = "2026-2027-1"
        override suspend fun schedule(term: String?): SourceSchedule = error("不应查询课程")
        override suspend fun changes(term: String) = emptyList<ScheduleChangeEvent>()
        override suspend fun examSchedule(term: String?) = emptyList<ExamItem>()
        override suspend fun termStart(term: String): TermStartData {
            requested += term
            onStart()
            return TermStartData(term, "2026-09-21", 20)
        }
        override suspend fun termList() = emptyList<String>()
        override suspend fun textbooks(studentId: String, term: String?) = emptyList<TextbookItem>()
    }

    @Test fun selectedTermUsesScheduleCacheEvenWhenCurrentTermIsDifferent() = runBlocking {
        val cache = Store()
        ScheduleCache.writeCurrentTerm(cache, "2026-2027-1")
        ScheduleCache.writeStartDate(cache, "2025-2026-2", LocalDate(2026, 3, 2))
        val calendar = SportsScheduleCalendar(cache, { error("已有日程缓存，不应登录") }, { true })
        assertEquals(LocalDate(2026, 3, 2), calendar.start(SportsTerm("sports-id", "2025~2026学年下学期")))
    }

    @Test fun missingDateIsFetchedFromScheduleAndSharedWithTheScheduleCache() = runBlocking {
        val cache = Store()
        val api = Source()
        val calendar = SportsScheduleCalendar(cache, { api }, { true })
        val term = SportsTerm("unrelated-sports-id", "2026~2027学年上学期")
        assertEquals(LocalDate(2026, 9, 21), calendar.start(term))
        assertEquals(LocalDate(2026, 9, 21), ScheduleCache.readStartDate(cache, "2026-2027-1"))
        calendar.start(term)
        assertEquals(listOf("2026-2027-1"), api.requested)
    }

    @Test fun accountSwitchDuringFetchCannotWriteIntoTheOldAccount() = runBlocking {
        val cache = Store()
        var current = true
        val api = Source().apply { onStart = { current = false } }
        val calendar = SportsScheduleCalendar(cache, { api }, { current })
        try {
            calendar.start(SportsTerm("id", "2026~2027学年上学期"))
            fail("切换后的请求不能写回")
        } catch (_: AccountSwitchedException) { }
        assertTrue(cache.values.isEmpty())
    }

    @Test fun semesterMatchingDoesNotGuessAmbiguousNames() {
        assertEquals("2026-2027-1", sportsScheduleTerm("2026~2027学年上学期"))
        assertEquals("2025-2026-2", sportsScheduleTerm("2025-2026第二学期"))
        assertEquals("2026-2027-1", sportsScheduleTerm("2026-2027-1"))
        assertNull(sportsScheduleTerm("2026-2027学年"))
        assertNull(sportsScheduleTerm("2026-2028学年上学期"))
    }
}
