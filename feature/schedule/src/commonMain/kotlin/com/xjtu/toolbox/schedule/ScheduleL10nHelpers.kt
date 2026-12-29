package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable
import kotlinx.datetime.DayOfWeek
import kotlin.time.Instant

internal fun remainingDueLabel(now: Instant, deadline: Instant, strings: ScheduleStringsTable = ScheduleStrings.current): String {
    val totalMinutes = (deadline - now).inWholeMinutes.coerceAtLeast(0)
    val days = (totalMinutes / (24 * 60)).toInt()
    val hours = (totalMinutes % (24 * 60) / 60).toInt()
    return when {
        days > 0 && hours > 0 -> strings.upcomingRemainingDaysHours(days.toString(), hours.toString())
        days > 0 -> strings.upcomingRemainingDays(days)
        hours > 0 -> strings.upcomingRemainingHours(hours)
        else -> strings.upcomingRemainingUnderHour
    }
}

internal fun attendanceStatusName(status: WaterType, strings: ScheduleStringsTable): String = when (status) {
    WaterType.NORMAL -> strings.attendanceNormal
    WaterType.LATE -> strings.attendanceLate
    WaterType.ABSENCE -> strings.attendanceAbsence
    WaterType.LEAVE -> strings.attendanceLeave
    WaterType.UNKNOWN -> strings.attendanceUnknown
}

internal fun weekdayChars(strings: ScheduleStringsTable): List<String> = listOf(
    strings.weekdayChar1,
    strings.weekdayChar2,
    strings.weekdayChar3,
    strings.weekdayChar4,
    strings.weekdayChar5,
    strings.weekdayChar6,
    strings.weekdayChar7,
)

internal fun weekdayCharLabel(isoDay: Int, strings: ScheduleStringsTable): String =
    weekdayChars(strings).getOrElse(isoDay - 1) { "?" }

internal fun localizedWeekdayShort(isoDay: Int, language: ResolvedLanguage = AppLocale.current): String {
    val dow = DayOfWeek.entries.getOrNull(isoDay - 1) ?: return "?"
    return L10nFormat.weekdayShort(dow, language)
}

internal fun localizedWeekdayFull(isoDay: Int, language: ResolvedLanguage = AppLocale.current): String {
    val dow = DayOfWeek.entries.getOrNull(isoDay - 1) ?: return "?"
    return L10nFormat.weekdayFull(dow, language)
}

internal fun localizedWeekNote(status: TermWeeks.Status, strings: ScheduleStringsTable = ScheduleStrings.current): String? =
    when (status) {
        is TermWeeks.Status.BeforeTerm -> strings.weekNoteBeforeTerm(status.weeksAhead)
        is TermWeeks.Status.AfterTerm -> strings.weekNoteAfterTerm
        is TermWeeks.Status.NotStartedYet -> strings.weekNoteNotStarted(status.firstTeachWeek)
        is TermWeeks.Status.InTerm, is TermWeeks.Status.Unknown -> null
    }

internal fun nextExamLabel(next: ExamCountdown.Next, strings: ScheduleStringsTable = ScheduleStrings.current): String =
    when (next.daysLeft) {
        0 -> strings.examNextToday
        1 -> strings.examNextTomorrow
        else -> strings.examNextInDays(next.daysLeft)
    }
