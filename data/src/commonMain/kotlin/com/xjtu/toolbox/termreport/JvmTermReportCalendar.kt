package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.calendar.SchoolCalendarApi
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

internal val reportCalendar get() = TermReportCalendar(keyValueStore("term_report_terms")) { SchoolCalendarApi().terms() }

/** 优先恢复已经见过的学期，回顾本地存档时无需再请求校历。 */
suspend fun cachedReportTerm(code: String): KnownTerm? = withContext(Dispatchers.IO) {
    reportCalendar.cachedReportTerm(code)
}

/** 拉校历并和本机记过的合并；拉不到就只用记过的。 */
suspend fun knownTerms(): List<KnownTerm> = withContext(Dispatchers.IO) {
    reportCalendar.knownTerms()
}

suspend fun knownTermsWithHistory(base: List<KnownTerm>? = null): List<KnownTerm> = withContext(Dispatchers.IO) {
    reportCalendar.knownTermsWithHistory(base)
}

/** 记下问教务补到的学期（开学日、周数），往期总结和年度总结以后都能用。 */
internal fun rememberResolved(t: KnownTerm) = reportCalendar.rememberResolved(t)

suspend fun termStatus(today: LocalDate = todayOnCampus(), history: Boolean = false): TermStatus =
    withContext(Dispatchers.IO) { reportCalendar.status(today, history) }
