package com.xjtu.toolbox.fitness

import kotlinx.datetime.LocalDate
import kotlin.test.*

class SportsRunPlanningTest {
    private val start = LocalDate(2026, 9, 7)

    @Test fun formulaWeightsBOnceAndPreservesHalfPoints() {
        assertEquals(30.0, SportsRunCounts(20, 20).points)
        assertEquals(39.5, SportsRunCounts(39, 1).points)
        val result = sportsRunForecast(start, start, SportsRunCounts(20, 20), 0)
        assertEquals(10, result.requiredA)
        assertEquals(20, result.requiredB)
    }

    @Test fun weeksStartOnMondayAndUnusedPastQuotaDoesNotRollOver() {
        assertEquals(56, sportsRunForecast(start, LocalDate(2026, 9, 6), SportsRunCounts(0, 0), null).remainingMax)
        val sunday = sportsRunForecast(start, LocalDate(2026, 9, 13), SportsRunCounts(0, 0), 4)
        val monday = sportsRunForecast(start, LocalDate(2026, 9, 14), SportsRunCounts(0, 0), 0)
        assertEquals(1, sunday.week)
        assertEquals(2, monday.week)
        assertEquals(52, sunday.remainingMax)
        assertEquals(52, monday.remainingMax)
        assertEquals(36, sportsRunForecast(start, LocalDate(2026, 10, 5), SportsRunCounts(0, 0), 4).remainingMax)
    }

    @Test fun week14IsInclusiveButWeek15HasNoRemainingCapacity() {
        val lastDay = LocalDate(2026, 12, 13)
        val possible = sportsRunForecast(start, lastDay, SportsRunCounts(39, 0), 3)
        assertEquals(14, possible.week)
        assertEquals(lastDay, possible.deadline)
        assertEquals(SportsRunOutlook.POSSIBLE, possible.outlook)
        assertEquals(SportsRunOutlook.IMPOSSIBLE, sportsRunForecast(start, lastDay, SportsRunCounts(39, 0), 4).outlook)
        val ended = sportsRunForecast(start, LocalDate(2026, 12, 14), SportsRunCounts(39, 0), 0)
        assertEquals(0, ended.remainingMax)
        assertEquals(SportsRunOutlook.IMPOSSIBLE, ended.outlook)
    }

    @Test fun unknownThisWeekProducesRangeAndNeverAssumesZero() {
        val result = sportsRunForecast(start, LocalDate(2026, 12, 10), SportsRunCounts(39, 0), null)
        assertEquals(0, result.remainingMin)
        assertEquals(4, result.remainingMax)
        assertEquals(SportsRunOutlook.CHECK_THIS_WEEK, result.outlook)
        assertEquals(SportsRunOutlook.IMPOSSIBLE,
            sportsRunForecast(start, LocalDate(2026, 12, 10), SportsRunCounts(35, 0), null).outlook)
        assertEquals(SportsRunOutlook.ACHIEVED,
            sportsRunForecast(start, LocalDate(2026, 12, 14), SportsRunCounts(39, 2), null).outlook)
    }

    @Test fun groupedDatesCanCrossTheYearButAmbiguousRowsStayUnknown() {
        val winter = LocalDate(2026, 11, 30)
        assertEquals(LocalDate(2027, 1, 2), sportsRunDate("1月", "2日", winter))
        assertEquals(LocalDate(2026, 12, 1), sportsRunDate("2026年12月", "12-01", winter))
        assertNull(sportsRunDate("12月", "11-30", winter))
        assertNull(sportsRunDate("不明月份", "2日", winter))
        assertNull(sportsRunDate("2026年2月", "30日", winter))
    }

    @Test fun validDatesOutsideTheTeachingWeeksRemainParsedAndCountedAsOutsideOnly() {
        assertEquals(LocalDate(2026, 8, 31), sportsRunDate("8月", "31日", start))
        val rows = listOf(
            SportsRunRecord("outside", "", "", emptyList(), SportsRunKind.A, "8月", "31日", 1, false),
            SportsRunRecord("inside", "", "", emptyList(), SportsRunKind.B, "9月", "7日", 1, false),
        )
        val weeks = sportsRunWeeks(rows, start, SportsRunCounts(1, 1))
        assertTrue(weeks.complete)
        assertEquals(1, weeks.outsidePeriodRecords)
        assertEquals(0, weeks.unparsedRecords)
        assertEquals(setOf(1), weeks.observedWeeks)
        assertEquals(1, weeks.totalA)
        assertEquals(1, weeks.totalB)
    }

    @Test fun completeWeeksRequireCountsDatesAndAgreementWithTheSchoolTotal() {
        val rows = listOf(
            SportsRunRecord("a", "", "", emptyList(), SportsRunKind.A, "2026年9月", "7日", 2, false),
            SportsRunRecord("b", "", "", emptyList(), SportsRunKind.B, "2026年9月", "8日", 1, false),
        )
        val weeks = sportsRunWeeks(rows, start, SportsRunCounts(2, 1))
        assertTrue(weeks.complete)
        assertEquals(SportsRunWeek(1, 2, 1), weeks.weeks.first())
        assertFalse(sportsRunWeeks(rows, start, SportsRunCounts(3, 1)).complete)
        assertFalse(sportsRunWeeks(rows.map { it.copy(count = null) }, start, SportsRunCounts(2, 1)).complete)
        assertFalse(sportsRunWeeks(null, start, SportsRunCounts(0, 0)).complete)
        assertTrue(sportsRunWeeks(emptyList(), start, SportsRunCounts(0, 0)).complete)
    }

    @Test fun countParsingDoesNotTurnMissingOrFractionalDataIntoRuns() {
        assertEquals(1, sportsCount("+1次"))
        assertEquals(2, sportsCount("2.00"))
        assertEquals(0, sportsCount("0"))
        listOf("", "--", "-1", "0.5次", "NaN", "Infinity", "100001").forEach { assertNull(sportsCount(it), it) }
    }

    @Test fun recordCountIsSeparatedFromDistanceWithoutRelaxingAggregateCountParsing() {
        assertEquals(1, sportsRunRecordCount("1次/2.32公里"))
        assertEquals(1, sportsRunRecordCount("1次/2.1公里"))
        assertEquals(2, sportsRunRecordCount("2 次 ／ 3.04 公里"))
        assertEquals(1, sportsRunRecordCount(" 1次\u00a0/ 2.14 km "))
        assertEquals(1, sportsRunRecordCount("1.0次/2.03千米"))
        assertEquals(0, sportsRunRecordCount("0次/0公里"))
        assertEquals(3, sportsRunRecordCount("3次"))
        assertNull(sportsCount("1次/2.32公里"))
        listOf("", "2.32公里", "1/2.32公里", "0.5次/2.32公里", "-1次/2.32公里",
            "1次/未知公里", "1次/-2公里", "1次/2公里/3次", "100001次/2.32公里").forEach {
            assertNull(sportsRunRecordCount(it), it)
        }
        val date = sportsRunDate("2026年12月", "12月1日", LocalDate(2026, 9, 14))
        assertEquals(LocalDate(2026, 12, 1), date)
    }

    @Test fun partialRecordsRetainKnownWeeksEvenWhenTotalsDifferOrOtherRowsAreUnparseable() {
        val records = listOf(
            SportsRunRecord("a", "", "", emptyList(), SportsRunKind.A, "9月", "7日", 3, false),
            SportsRunRecord("b", "", "", emptyList(), SportsRunKind.B, "9月", "8日", 1, false),
            SportsRunRecord("unknown", "", "", emptyList(), SportsRunKind.A, "不明", "不明", 1, false),
        )
        val weeks = sportsRunWeeks(records, start, SportsRunCounts(8, 2))
        assertFalse(weeks.complete)
        assertEquals(setOf(1), weeks.observedWeeks)
        assertEquals(SportsRunWeek(1, 3, 1), weeks.weeks.first())
        assertEquals(SportsRunWeek(2, 0, 0), weeks.weeks[1])
        assertEquals(1, weeks.unparsedRecords)
        assertEquals(3, weeks.totalA)
        assertEquals(1, weeks.totalB)
        assertTrue(sportsRunWeeks(null, start, SportsRunCounts(0, 0)).observedWeeks.isEmpty())
    }

    @Test fun displayedDayLabelsCanIncludeWeekdaysOrAnExplicitMonth() {
        assertEquals(LocalDate(2026, 12, 1), sportsRunDate("12月", "1日（周二）", start))
        assertEquals(LocalDate(2026, 12, 1), sportsRunDate("", "12月1日 星期二", start))
        assertEquals(LocalDate(2026, 12, 1), sportsRunDate("2026年12月", "12-01 周二", start))
        assertNull(sportsRunDate("11月", "12-01 周二", start))
        assertEquals(LocalDate(2026, 12, 1), sportsRunDate("12月", "12-01 08:20", start))
        assertEquals(LocalDate(2026, 12, 1), sportsRunDate("12月", "周二 1号", start))
        assertNull(sportsRunDate("12月", "待定 1号", start))
    }

    @Test fun partialCurrentWeekRecordsAlreadyConsumeTheRemainingQuota() {
        val today = LocalDate(2026, 12, 13)
        val counts = SportsRunCounts(39, 0)
        val partial = sportsRunForecast(start, today, counts, null, thisWeekObserved = 3)
        assertEquals(0, partial.remainingMin)
        assertEquals(1, partial.remainingMax)
        assertEquals(40.0, partial.maximumPoints)
        assertEquals(SportsRunOutlook.CHECK_THIS_WEEK, partial.outlook)
        val full = sportsRunForecast(start, today, counts, null, thisWeekObserved = 4)
        assertEquals(0, full.remainingMax)
        assertEquals(SportsRunOutlook.IMPOSSIBLE, full.outlook)
    }
}
