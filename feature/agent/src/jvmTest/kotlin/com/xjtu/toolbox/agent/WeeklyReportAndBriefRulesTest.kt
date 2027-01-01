package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.lms.LmsDue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class WeeklyReportAndBriefRulesTest {

    private val accountA = "brief_test_a"
    private val accountB = "brief_test_b"

    private val sampleText = object : WeeklyReportText {
        override fun homeworkSummary(total: Int, completed: Int, overdue: Int): String =
            "hw:$total:$completed:$overdue"

        override fun nextWeekDdl(names: String, totalCount: Int): String =
            "ddl:$names:$totalCount"

        override fun cardSpent(thisWeek: String, prevWeek: String?, diffPercent: Int?): String =
            "card:$thisWeek:${prevWeek ?: "none"}:${diffPercent ?: "none"}"

        override val tipOverdue = "tip_overdue"
        override val tipUpcoming = "tip_upcoming"
        override val tipChill = "tip_chill"
    }

    @AfterTest
    fun cleanup() {
        PidaiBriefRules.clearAccount(accountA)
        PidaiBriefRules.clearAccount(accountB)
        WeeklyReportPreferences.clearAccount(accountA)
        WeeklyReportPreferences.clearAccount(accountB)
    }

    @Test
    fun emptyDataReturnsNullReport() {
        val stats = WeeklyReportFacts.compute(
            dues = emptyList(),
            transactions = emptyList(),
            today = LocalDate(2026, 4, 19),
            nowMs = Instant.parse("2026-04-19T12:00:00Z").toEpochMilliseconds(),
        )
        assertFalse(stats.hasContent)
        assertNull(WeeklyReportFacts.format(stats, sampleText))
    }

    @Test
    fun exactDeadlineIsCountedOnce() {
        val deadline = "2026-04-19T12:00:00Z"
        val due = LmsDue(courseId = 1, courseName = "Math", activityId = 1, title = "HW", deadline = deadline, submitted = false)
        val stats = WeeklyReportFacts.compute(listOf(due), emptyList(), LocalDate(2026, 4, 19), Instant.parse(deadline).toEpochMilliseconds())
        assertEquals(0, stats.weekHomeworkCount)
        assertEquals(1, stats.totalUpcomingCount)
        assertFalse(PidaiBriefRules.WEEKLY_COMMENT_INSTRUCTION.contains("\"title\""))
    }

    @Test
    fun computesHomeworkUpcomingDdlAndCardSpendDiff() {
        val nowMs = Instant.parse("2026-04-19T12:00:00Z").toEpochMilliseconds()
        val today = LocalDate(2026, 4, 19)
        val dues = listOf(
            // Past 7 days: 1 completed, 1 overdue
            LmsDue(courseId = 1, courseName = "Math", activityId = 1, title = "HW1", deadline = "2026-04-15T12:00:00Z", submitted = true),
            LmsDue(courseId = 1, courseName = "Math", activityId = 2, title = "HW2", deadline = "2026-04-17T12:00:00Z", submitted = false),
            // Outside past 7 days
            LmsDue(courseId = 1, courseName = "Math", activityId = 3, title = "Old", deadline = "2026-04-01T12:00:00Z", submitted = false),
            // Next 7 days: 4 unsubmitted (sorted by deadline, max 3 names), 1 submitted (ignored)
            LmsDue(courseId = 2, courseName = "CS", activityId = 4, title = "D4", deadline = "2026-04-25T12:00:00Z", submitted = false),
            LmsDue(courseId = 2, courseName = "CS", activityId = 5, title = "D1", deadline = "2026-04-20T12:00:00Z", submitted = false),
            LmsDue(courseId = 2, courseName = "CS", activityId = 6, title = "D2", deadline = "2026-04-21T12:00:00Z", submitted = false),
            LmsDue(courseId = 2, courseName = "CS", activityId = 7, title = "", deadline = "2026-04-22T12:00:00Z", submitted = false),
            LmsDue(courseId = 2, courseName = "CS", activityId = 8, title = "Done", deadline = "2026-04-21T15:00:00Z", submitted = true),
        )
        val txs = listOf(
            // This week: 2026-04-13..2026-04-19
            WeeklyReportCardSpend(-12.0, "2026-04-13 08:00:00"),
            WeeklyReportCardSpend(-38.0, "2026-04-19 18:00:00"),
            WeeklyReportCardSpend(100.0, "2026-04-19 09:00:00"), // recharge ignored
            // Previous week: 2026-04-06..2026-04-12
            WeeklyReportCardSpend(-25.0, "2026-04-06 12:00:00"),
            WeeklyReportCardSpend(-15.0, "2026-04-12 20:00:00"),
        )

        val stats = WeeklyReportFacts.compute(dues, txs, today, nowMs)
        assertEquals(2, stats.weekHomeworkCount)
        assertEquals(1, stats.weekOverdueCount)
        assertEquals(1, stats.completedCount)
        assertEquals(4, stats.totalUpcomingCount)
        assertEquals(listOf("D1", "D2", "CS"), stats.upcomingDeadlines)
        assertEquals(50.0, stats.thisWeekSpend)
        assertEquals(40.0, stats.prevWeekSpend)
        assertEquals(25, stats.spendDiffPercent)

        val formatted = assertNotNull(WeeklyReportFacts.format(stats, sampleText))
        assertEquals(
            listOf(
                "hw:2:1:1",
                "ddl:D1\u3001D2\u3001CS:4",
                "card:50:40:25",
            ),
            formatted.lines,
        )
        assertEquals("tip_overdue", formatted.fallbackComment)
    }

    @Test
    fun selectsFallbackTipsAndFormatsMoney() {
        val upcomingOnly = WeeklyReportStats(totalUpcomingCount = 1, upcomingDeadlines = listOf("Lab"))
        assertEquals("tip_upcoming", WeeklyReportFacts.format(upcomingOnly, sampleText)?.fallbackComment)

        val chillOnly = WeeklyReportStats(thisWeekSpend = 12.50, prevWeekSpend = 0.0)
        val chill = assertNotNull(WeeklyReportFacts.format(chillOnly, sampleText))
        assertEquals(listOf("card:12.5:none:none"), chill.lines)
        assertEquals("tip_chill", chill.fallbackComment)

        assertEquals("12", WeeklyReportFacts.moneyText(12.0))
        assertEquals("12.5", WeeklyReportFacts.moneyText(12.50))
        assertEquals("12.34", WeeklyReportFacts.moneyText(12.34))
    }

    @Test
    fun briefWindowsRespectLevelAndSundayWeeklyToggle() {
        // 2026-04-19 is Sunday; 2026-04-20 is Monday
        val sundayMorning = LocalDateTime(2026, 4, 19, 6, 30)
        val sundayPreMorning = LocalDateTime(2026, 4, 19, 6, 29)
        val sundayEveningEarly = LocalDateTime(2026, 4, 19, 20, 0)
        val sundayEveningBoth = LocalDateTime(2026, 4, 19, 20, 30)
        val sundayPostEvening = LocalDateTime(2026, 4, 19, 23, 0)
        val mondayEvening = LocalDateTime(2026, 4, 20, 21, 0)

        assertTrue(PidaiBriefRules.dueBriefs(sundayMorning, ProactiveLevel.OFF, weeklyEnabled = true).isEmpty())
        assertTrue(PidaiBriefRules.dueBriefs(sundayEveningBoth, ProactiveLevel.OFF, weeklyEnabled = true).isEmpty())
        assertTrue(PidaiBriefRules.dueBriefs(sundayPreMorning, ProactiveLevel.STANDARD, weeklyEnabled = true).isEmpty())

        assertEquals(listOf(PidaiBriefRules.Kind.MORNING), PidaiBriefRules.dueBriefs(sundayMorning, ProactiveLevel.LOW, weeklyEnabled = false))
        assertEquals(listOf(PidaiBriefRules.Kind.MORNING), PidaiBriefRules.dueBriefs(sundayMorning, ProactiveLevel.STANDARD, weeklyEnabled = true))

        // LOW suppresses evening brief but allows Sunday weekly report when toggled on
        assertEquals(listOf(PidaiBriefRules.Kind.WEEKLY), PidaiBriefRules.dueBriefs(sundayEveningBoth, ProactiveLevel.LOW, weeklyEnabled = true))
        assertTrue(PidaiBriefRules.dueBriefs(sundayEveningBoth, ProactiveLevel.LOW, weeklyEnabled = false).isEmpty())

        assertEquals(listOf(PidaiBriefRules.Kind.WEEKLY), PidaiBriefRules.dueBriefs(sundayEveningEarly, ProactiveLevel.STANDARD, weeklyEnabled = true))
        assertEquals(
            listOf(PidaiBriefRules.Kind.EVENING, PidaiBriefRules.Kind.WEEKLY),
            PidaiBriefRules.dueBriefs(sundayEveningBoth, ProactiveLevel.STANDARD, weeklyEnabled = true),
        )
        assertTrue(PidaiBriefRules.dueBriefs(sundayPostEvening, ProactiveLevel.STANDARD, weeklyEnabled = true).isEmpty())
        assertEquals(listOf(PidaiBriefRules.Kind.EVENING), PidaiBriefRules.dueBriefs(mondayEvening, ProactiveLevel.STANDARD, weeklyEnabled = true))
    }

    @Test
    fun schedulingBudgetAndOnceGuardWorkPerAccount() {
        assertEquals(PidaiTaskBudget.DAILY_BUDGET, PidaiBriefRules.DAILY_BUDGET)

        assertFalse(PidaiBriefRules.shouldSchedule("", ProactiveLevel.STANDARD, hasTasks = true))
        assertFalse(PidaiBriefRules.shouldSchedule(DEMO_ACCOUNT_ID, ProactiveLevel.STANDARD, hasTasks = true))
        assertFalse(PidaiBriefRules.shouldSchedule(accountA, ProactiveLevel.OFF, hasTasks = false))
        assertTrue(PidaiBriefRules.shouldSchedule(accountA, ProactiveLevel.OFF, hasTasks = true))
        assertTrue(PidaiBriefRules.shouldSchedule(accountA, ProactiveLevel.LOW, hasTasks = false))
        assertTrue(PidaiBriefRules.shouldSchedule(accountA, ProactiveLevel.STANDARD, hasTasks = false))

        assertFalse(PidaiBriefRules.hasRunToday(accountA, PidaiBriefRules.Kind.MORNING, "2026-04-19"))
        assertTrue(PidaiBriefRules.markOnce(accountA, PidaiBriefRules.Kind.MORNING, "2026-04-19"))
        assertFalse(PidaiBriefRules.markOnce(accountA, PidaiBriefRules.Kind.MORNING, "2026-04-19"))
        assertTrue(PidaiBriefRules.hasRunToday(accountA, PidaiBriefRules.Kind.MORNING, "2026-04-19"))
        // Independent per account and per kind and per day
        assertTrue(PidaiBriefRules.markOnce(accountB, PidaiBriefRules.Kind.MORNING, "2026-04-19"))
        assertTrue(PidaiBriefRules.markOnce(accountA, PidaiBriefRules.Kind.EVENING, "2026-04-19"))
        assertTrue(PidaiBriefRules.markOnce(accountA, PidaiBriefRules.Kind.MORNING, "2026-04-20"))

        assertFalse(WeeklyReportPreferences.isEnabled(accountA))
        WeeklyReportPreferences.setEnabled(true, accountA)
        assertTrue(WeeklyReportPreferences.isEnabled(accountA))
        assertFalse(WeeklyReportPreferences.isEnabled(accountB))
    }
}
