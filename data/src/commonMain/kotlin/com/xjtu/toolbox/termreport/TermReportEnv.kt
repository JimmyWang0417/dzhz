package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.AppCampusCardSource
import com.xjtu.toolbox.fitness.FitnessApi
import com.xjtu.toolbox.jwapp.CjcxApi
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.jwapp.withPreciseScores
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleSourceRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import java.io.File

/** JVM 宿主在共享统计接口之外提供原有补齐会话和文件目录。 */
interface TermReportEnv : ReportPageEnv {
    override val reportAccountId get() = AccountContext.activeAccountId
    override val reportAccountType get() = AccountContext.activeAccountType
    override val reportDispatcher get() = Dispatchers.IO
    override val calendar get() = reportCalendar

    override fun rememberedReportTerms() = reportCalendar.rememberedTerms()
    override suspend fun reportTerms(history: Boolean) = if (history) knownTermsWithHistory() else knownTerms()
    override suspend fun projectStory(refresh: Boolean) = loadProjectStory(refresh)
    override fun termArchive(account: String?) = TermReportStore.archive(this, account)
    override fun yearArchive(account: String?) = YearReportStore.archive(this, account)
    override fun termMeta(account: String?, code: String) = termArchive(account).termMeta(code)

    /** 存放生成过的总结（HTML）的目录。 */
    fun reportsDir(account: String?): File

    override val postgraduateAttendance: Boolean
        get() = runCatching { AccountStore().activeAccount()?.accountType == AccountType.POSTGRADUATE }
            .getOrDefault(reportAccountType == AccountType.POSTGRADUATE)

    override suspend fun attendanceForReport() = site(LoginType.ATTENDANCE)?.let(::AppAttendanceSource)

    override suspend fun campusCardForReport() = site(LoginType.CAMPUS_CARD)?.let { AppCampusCardSource(it) }

    override suspend fun fitnessForReport() = site(LoginType.FITNESS)?.let(::FitnessApi)

    override suspend fun scheduleForReport() = site(LoginType.JWXT)?.let(::JwxtScheduleApi)

    override suspend fun gradesForReport(): List<TermScore>? {
        val jwapp = site(LoginType.JWAPP) ?: return null
        val precise = runCatching { site(LoginType.JWXT)?.let { CjcxApi(it).getAllScores() } }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
        return JwappApi(jwapp).getGrade().withPreciseScores(precise)
    }

    override suspend fun fillReportSchedule(cache: ScheduleCacheStore, code: String, isCurrent: () -> Boolean): Boolean {
        val source = scheduleForReport() ?: return false
        ScheduleSourceRouter.ensureCached(cache, source, manager(), code, isCurrent = isCurrent)
        return true
    }

    override fun rememberReportTerm(term: KnownTerm) = rememberResolved(term)

    /** 后台可用的站点会话：没登录或需要验证时为 null，补齐就跳过这一项。 */
    suspend fun site(type: LoginType): SiteSession?

    suspend fun manager(): SessionManager?
}
