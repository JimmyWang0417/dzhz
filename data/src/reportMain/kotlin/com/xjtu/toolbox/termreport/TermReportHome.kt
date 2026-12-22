package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.home.CachedHomeStat
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate

/** 首页的揭晓提示和回顾状态由日期、校历与现有档案决定。 */
suspend fun termReportHomeStat(
    status: suspend (LocalDate) -> TermStatus,
    hasYear: (Int) -> Boolean,
    hasTerm: (String) -> Boolean,
    today: LocalDate = todayOnCampus(),
): HomeStat = annualHomeStat(today, hasYear) ?: semesterHomeStat(status(today), hasTerm)

/** 不调用校历源，也不打开手账正文；只查已记住的校历和当前账号的归档索引。 */
suspend fun cachedTermReportHomeStat(
    calendar: TermReportCalendar,
    hasYear: (Int) -> Boolean,
    hasTerm: (String) -> Boolean,
    now: Long,
): CachedHomeStat? {
    currentCoroutineContext().ensureActive()
    val today = campusDateTimeOf(now).date
    val stat = annualHomeStat(today, hasYear) ?: run {
        val terms = calendar.rememberedTerms()
        if (terms.isEmpty()) return null
        val status = reportStatusFor(today, terms)
        if (status.current == null && status.ended == null) return null
        semesterHomeStat(status, hasTerm)
    }
    currentCoroutineContext().ensureActive()
    return CachedHomeStat.throughCampusDay(stat, now)
}

private fun annualHomeStat(today: LocalDate, hasYear: (Int) -> Boolean): HomeStat? {
    val year = YearReportSchedule.availableYear(today)
    if (year >= 2026 && !hasYear(year)) return HomeStat("年度手账", "$year 年")
    val left = (YearReportSchedule.unlockDate(today.year).toEpochDays() - today.toEpochDays()).toInt()
    if (today.year >= 2026 && left in 1..30) {
        return HomeStat(if (left == 1) "明天揭晓" else "$left 天后揭晓", "${today.year} 年度手账")
    }
    return null
}

private fun semesterHomeStat(term: TermStatus, hasTerm: (String) -> Boolean): HomeStat {
    val ended = term.ended ?: return term.current?.let { (current, week) ->
        HomeStat("第 $week / ${current.weeks} 周", "学期结束后揭晓")
    } ?: HomeStat("还没到时候", "学期结束后生成")
    return HomeStat(if (hasTerm(ended.code)) "可回顾" else "已就绪", ended.name)
}
