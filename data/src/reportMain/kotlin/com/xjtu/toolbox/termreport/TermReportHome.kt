package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.data.l10n.DataStrings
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
    if (year >= 2026 && !hasYear(year)) return HomeStat(DataStrings.current.homeAnnualReport, DataStrings.current.homeYearLabel(year))
    val left = (YearReportSchedule.unlockDate(today.year).toEpochDays() - today.toEpochDays()).toInt()
    if (today.year >= 2026 && left in 1..30) {
        return HomeStat(if (left == 1) DataStrings.current.homeRevealTomorrow else DataStrings.current.homeRevealInDays(left), DataStrings.current.homeAnnualReportYear(today.year))
    }
    return null
}

private fun semesterHomeStat(term: TermStatus, hasTerm: (String) -> Boolean): HomeStat {
    val ended = term.ended ?: return term.current?.let { (current, week) ->
        HomeStat(DataStrings.current.homeWeekProgress(week, current.weeks), DataStrings.current.homeRevealAfterTerm)
    } ?: HomeStat(DataStrings.current.homeNotReadyYet, DataStrings.current.homeGeneratedAfterTerm)
    return HomeStat(if (hasTerm(ended.code)) DataStrings.current.homeReportReviewable else DataStrings.current.homeReportReady, ended.name)
}
