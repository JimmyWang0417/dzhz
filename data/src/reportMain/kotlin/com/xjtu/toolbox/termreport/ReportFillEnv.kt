package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore

/** Report generation uses the same bound sources as the campus screens. */
interface ReportFillEnv : ReportAnalysisEnv {
    val postgraduateAttendance: Boolean get() = reportAccountType == AccountType.POSTGRADUATE

    suspend fun attendanceForReport(): AttendanceSource?

    suspend fun campusCardForReport(): CampusCardSource?

    suspend fun fitnessForReport(): FitnessSource?

    suspend fun scheduleForReport(): JwxtScheduleSource?

    suspend fun gradesForReport(): List<TermScore>?

    suspend fun fillReportSchedule(cache: ScheduleCacheStore, code: String, isCurrent: () -> Boolean): Boolean

    fun rememberReportTerm(term: KnownTerm)

    fun saveFitness(stat: HomeStat, account: String?)
}
