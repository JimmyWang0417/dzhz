package com.xjtu.toolbox.demo

import com.xjtu.toolbox.calendar.CalendarEvent
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.calendar.SchoolTerm
import com.xjtu.toolbox.calendar.countWorkDays
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

class DemoSchoolCalendarSource internal constructor(private val schedule: DemoScheduleSource) : SchoolCalendarSource {
    val currentTerm: SchoolTerm = makeTerm(DEMO_CURRENT_TERM, demoTermStart, DEMO_TERM_WEEKS)

    override suspend fun terms(): List<SchoolTerm> = schedule.termList().map { term ->
        if (term == currentTerm.id) currentTerm else {
            val dates = schedule.termStart(term)
            makeTerm(term, LocalDate.parse(checkNotNull(dates.startDate)), dates.totalWeeks)
        }
    }.sortedBy { it.startDate }

    private fun makeTerm(code: String, start: LocalDate, weeks: Int): SchoolTerm {
        val end = start.plus(weeks * 7 - 1, DateTimeUnit.DAY)
        val year = code.substringBeforeLast('-')
        val autumn = code.endsWith("-1")
        val holidayStart = if (autumn) LocalDate(start.year, 10, 1) else LocalDate(start.year, 5, 1)
        val holidayDays = if (autumn) 7 else 5
        val events = listOf(
            event(if (autumn) "国庆假期" else "劳动节假期", holidayStart, holidayDays, "示例放假安排", "#196dd0"),
            event("期末考试周", end.plus(-13, DateTimeUnit.DAY), 14, "示例考试周，具体场次见日程", "#c46a16"),
        )
        return SchoolTerm(
            id = code,
            startDate = start,
            endDate = end,
            termName = "$year 学年${if (autumn) "第一学期" else "第二学期"}",
            yearName = year,
            totalWeeks = weeks,
            workDays = countWorkDays(start, end),
            events = events,
        )
    }

    private fun event(name: String, start: LocalDate, days: Int, remark: String, color: String) = CalendarEvent(
        id = "$name-$start",
        startDate = start,
        endDate = start.plus(days - 1, DateTimeUnit.DAY),
        name = name,
        remark = remark,
        days = days,
        colorHex = color,
    )
}
