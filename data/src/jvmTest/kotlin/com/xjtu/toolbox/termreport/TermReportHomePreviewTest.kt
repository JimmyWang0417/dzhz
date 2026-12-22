package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.beijingEpochMs
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.test.runTest
import java.util.UUID
import kotlin.test.*

class TermReportHomePreviewTest {
    private val store = keyValueStore("term-report-home-${UUID.randomUUID()}")
    private val calendar = TermReportCalendar(store) { fail("preview must not load the school calendar") }
    private val spring = KnownTerm("2025-2026-2", "第二学期", "2026-03-02", "2026-07-05", 18)

    @AfterTest fun clear() = store.clear()

    @Test fun annualCountdownAndDeadlineUseOnlyArchivePresenceAndCampusDate() = runTest {
        val before = beijingEpochMs("2026-12-25 23:59:59")
        val unlock = beijingEpochMs("2026-12-26 00:00:00")
        val first = cachedTermReportHomeStat(calendar, { fail("not yet available") }, { fail("not needed") }, before)
        assertEquals(HomeStat("明天揭晓", "2026 年度手账"), first?.stat)
        assertEquals(unlock - 1L, first?.validThrough)
        val ready = cachedTermReportHomeStat(calendar, { assertEquals(2026, it); false }, { fail("not needed") }, unlock)
        assertEquals(HomeStat("年度手账", "2026 年"), ready?.stat)
        assertNull(cachedTermReportHomeStat(calendar, { true }, { false }, unlock))
        assertTrue(store.keys().isEmpty())
    }

    @Test fun knownWeeksAndArchivedSemesterUseTheSameHomeLabelsWithoutUpdatingTheCalendar() = runTest {
        val snapshot = AppJson.encodeToString(listOf(spring))
        store.putString("terms", snapshot)
        val last = beijingEpochMs("2026-07-05 18:00:00")
        val monday = beijingEpochMs("2026-07-06 00:00:00")
        val first = cachedTermReportHomeStat(calendar, { false }, { fail("not ended") }, last)
        assertEquals(HomeStat("第 18 / 18 周", "学期结束后揭晓"), first?.stat)
        assertEquals(monday - 1L, first?.validThrough)
        for (archived in listOf(false, true)) {
            val preview = cachedTermReportHomeStat(calendar, { false }, { assertEquals(spring.code, it); archived }, monday)
            val same = termReportHomeStat({ TermStatus(spring, null) }, { false }, { archived }, campusDateTimeOf(monday).date)
            assertEquals(same, preview?.stat)
            assertEquals(if (archived) "可回顾" else "已就绪", preview?.stat?.value)
        }
        assertEquals(snapshot, store.getString("terms"))
        assertEquals(setOf("terms"), store.keys())
    }

    @Test fun missingCorruptAndFutureOnlyTermsDoNotInventAStatus() = runTest {
        val now = beijingEpochMs("2026-02-24 10:00:00")
        for (raw in listOf("[]", "broken", AppJson.encodeToString(listOf(spring)))) {
            store.putString("terms", raw)
            assertNull(cachedTermReportHomeStat(calendar, { false }, { false }, now))
            assertEquals(raw, store.getString("terms"))
        }
    }
}
