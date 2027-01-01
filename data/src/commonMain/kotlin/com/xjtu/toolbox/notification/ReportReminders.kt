package com.xjtu.toolbox.notification

import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.termreport.ReportReminder
import com.xjtu.toolbox.termreport.TermReportGrades
import com.xjtu.toolbox.termreport.YearReportReminder
import com.xjtu.toolbox.util.CampusTimeZone
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime

/**
 * 手账提醒：学期手账写好了、成绩出齐了、年度手账写好了。什么时候发、发过没有都在这里，各端只管取成绩和送达。
 *
 * [deliver] 真的送出去了才返回 true；没送出去（没授权、中途换了账号）就不记，下一轮再试。
 */
class ReportReminders(
    private val account: String?,
    private val cache: () -> ScheduleCacheStore,
    private val isCurrent: () -> Boolean,
    private val clock: () -> Instant = { Clock.System.now() },
    private val deliver: suspend (ReminderMessage) -> Boolean,
) {
    private val today: LocalDate get() = clock().toLocalDateTime(CampusTimeZone).date

    /**
     * 后台查完成绩后调：记下各学期哪些课已出分（只记出没出，不存分数），再看学期手账该不该提醒。
     *
     * [timetable] 只在要补查学分时才取。[skipEnded] 见 [TermReportGrades.notificationAfterGrades]。
     */
    suspend fun afterGrades(
        terms: List<TermScore>,
        skipEnded: Boolean = false,
        timetable: suspend () -> JwxtScheduleSource?,
    ) {
        if (!isCurrent()) return
        TermReportGrades.recordGraded(terms, account)
        send(ReminderMessage.TERM_REPORT) {
            TermReportGrades.notificationAfterGrades(cache(), account, timetable, today, skipEnded)
        }
    }

    /** 年度手账：只读本机、不联网，与成绩提醒开没开无关。每个账号每年一次。 */
    suspend fun year() = send(ReminderMessage.YEAR_REPORT) { YearReportReminder.notificationIfDue(account, today) }

    private suspend fun send(tag: String, find: suspend () -> ReportReminder?) {
        if (!isCurrent()) return
        val reminder = try {
            find()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return
        if (isCurrent() && deliver(ReminderMessage(tag, reminder.title, reminder.text, AppRoute.TermReport))) reminder.commit()
    }
}
