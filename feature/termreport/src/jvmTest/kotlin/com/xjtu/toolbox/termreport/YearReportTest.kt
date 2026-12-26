package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YearReportTest {

    @Test
    fun unlocksOnDecember26BeijingDate() {
        assertEquals(2025, YearReportSchedule.availableYear(LocalDate(2026, 12, 25)), "12 月 25 日还是去年那份")
        assertEquals(2026, YearReportSchedule.availableYear(LocalDate(2026, 12, 26)))
        assertEquals(2026, YearReportSchedule.availableYear(LocalDate(2027, 1, 1)), "元旦之后看的还是刚过去那年")
        assertEquals(2026, YearReportSchedule.availableYear(LocalDate(2027, 12, 25)))
    }

    @Test
    fun countsUntilTodayThisYearAndWholeYearAfterwards() {
        assertEquals(LocalDate(2026, 12, 26), YearReportSchedule.until(2026, LocalDate(2026, 12, 26)))
        assertEquals(LocalDate(2026, 12, 31), YearReportSchedule.until(2026, LocalDate(2027, 1, 3)))
    }

    @Test
    fun cohortUsesSchoolingYearsWhenKnown() {
        // 2022 级四年制：2026 年 6 月毕业
        assertTrue(Cohort(2022, false, enrolledThisFall = false, schoolingYears = 4).graduatedThisYear(2026))
        // 2022 级五年制（临床医学等）：秋季还有课，明年才毕业
        val five = Cohort(2022, false, enrolledThisFall = true, schoolingYears = 5)
        assertFalse(five.graduatedThisYear(2026))
        assertTrue(five.graduatesNextYear(2026))
        assertEquals(5, five.yearInSchool(2026))
        // 2023 级五年制：大四，不说明年毕业
        val third = Cohort(2023, false, enrolledThisFall = true, schoolingYears = 5)
        assertFalse(third.graduatesNextYear(2026))
        assertEquals(4, third.yearInSchool(2026))
    }

    @Test
    fun cohortWithoutSchoolingYearsNeverClaimsNextYearGraduation() {
        val c = Cohort(2023, false, enrolledThisFall = true)
        assertNull(c.graduationYear)
        assertFalse(c.graduatesNextYear(2026), "不知道学制就不说哪年毕业")
        // 没有学制就不说毕业：秋季课表没缓存的在读同学会被误判
        assertFalse(Cohort(2022, false, enrolledThisFall = false).graduatedThisYear(2026))
        assertFalse(c.fromProfile)
    }

    @Test
    fun canteenNameDropsWindowDetails() {
        assertEquals("康桥苑", canteenOf("康桥苑一楼 03 窗口"))
        assertEquals("南洋餐厅", canteenOf("南洋餐厅二楼"))
        assertEquals("兴华超市", canteenOf("兴华超市"))
    }

    @Test
    fun festivalsAreSortedAndInsideTheYear() {
        val list = festivals(2026)
        assertEquals(list.sortedBy { it.second }, list)
        assertTrue(list.all { it.second.year == 2026 })
        assertEquals(LocalDate(2026, 9, 25), list.first { it.first == "中秋" }.second)
        assertFalse(list.any { it.first in setOf("情人节", "七夕", "清明") }, "不收情人节、七夕、清明")
    }

    @Test
    fun eventsCarrySources() {
        assertTrue(YearEvents.events(2026).all { it.source.startsWith("http") && it.date.year == 2026 })
        assertTrue(YearEvents.events(2031).isEmpty(), "没写到的年份不编")
    }

    @Test
    fun yearReminderFiresOncePerYearInsideTheWindow() {
        val sent = mutableSetOf<Int>()
        assertNull(YearReportReminder.dueYear(LocalDate(2026, 12, 25)) { it in sent }, "12 月 25 日还没到")
        assertEquals(2026, YearReportReminder.dueYear(LocalDate(2026, 12, 26)) { it in sent })
        sent += 2026
        assertNull(YearReportReminder.dueYear(LocalDate(2026, 12, 27)) { it in sent }, "发过就不再发")
        assertNull(YearReportReminder.dueYear(LocalDate(2027, 2, 1)) { false }, "过了次年 1 月底不补发")
        assertEquals(2026, YearReportReminder.dueYear(LocalDate(2027, 1, 20)) { false }, "1 月里还能补发")
        assertNull(YearReportReminder.dueYear(LocalDate(2025, 12, 30)) { false }, "盒子 2026 年才有")
    }

    @Test
    fun bodyClassesWorkWithOrWithoutExistingClass() {
        assertEquals("<body class=\"nointro private\"><p>", withBodyClasses("<body><p>", listOf("nointro", "private")))
        assertEquals("<body class=\"paper nointro\">", withBodyClasses("<body class=\"paper\">", listOf("nointro")))
        assertEquals("<body>", withBodyClasses("<body>", emptyList()))
    }

    @Test
    fun sensitiveNumbersAreMarkedAtGeneration() {
        assertEquals("均分 <span class=\"sens\">85.0</span>", sensHtml("均分 85.0"))
        assertEquals("GPA 比上学期高 <span class=\"sens\">0.40</span>", sensHtml("GPA 比上学期高 0.40"))
        assertEquals("GPA 涨了 <span class=\"sens\">0.31</span>，接着来", sensHtml("GPA 涨了 0.31，接着来"))
        assertEquals("单笔最大 <span class=\"sens\">¥128</span>", sensHtml("单笔最大 ¥128"))
        assertEquals("GPA <span class=\"sens\">3,50</span>", sensHtml("GPA 3,50"), "德语区域的逗号小数")
        assertEquals("均分 <span class=\"sens\">85,5</span>", sensHtml("均分 85,5"))
        assertEquals("上了 812 节课", sensHtml("上了 812 节课"), "普通数字不打码")
        assertEquals("&lt;b&gt;", sensHtml("<b>"), "照样转义")
    }

    @Test
    fun keywordFallsBackWhenNothingStandsOut() {
        val empty = YearReport(2026, LocalDate(2026, 1, 1), LocalDate(2026, 12, 26),
            null, null, null, null, null, null, null, null, null)
        assertEquals("如常", empty.keyword())
    }
}
