package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.AppCampusCardSource
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.fitness.FitnessApi
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.jwapp.CjcxApi
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.jwapp.withPreciseScores
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleSourceRouter
import kotlinx.coroutines.CancellationException
import java.io.File

/** 安卓和电脑共用的联网部分：两端只说站点会话怎么拿、存档放哪个目录。 */
abstract class SiteTermReportEnv : TermReportEnv {

    /** 存放生成过的总结（HTML）的目录。 */
    abstract fun reportsDir(account: String?): File

    /** 后台可用的站点会话：没登录或需要验证时为 null，补齐就跳过这一项。 */
    abstract suspend fun site(type: LoginType): SiteSession?

    abstract suspend fun manager(): SessionManager?

    override fun reports(account: String?): ReportFiles = DirReportFiles(reportsDir(account))

    override suspend fun jwxt(): JwxtScheduleSource? = site(LoginType.JWXT)?.let { JwxtScheduleApi(it) }

    override suspend fun cacheSchedule(jwxt: JwxtScheduleSource, cache: ScheduleCacheStore, termCode: String, isCurrent: () -> Boolean) =
        ScheduleSourceRouter.ensureCached(cache, jwxt, manager(), termCode, isCurrent = isCurrent)

    override suspend fun attendance(): AttendanceApi? = site(LoginType.ATTENDANCE)?.let { AttendanceApi(it) }

    override suspend fun scores(): List<TermScore>? {
        val site = site(LoginType.JWAPP) ?: return null
        val precise = runCatching { site(LoginType.JWXT)?.let { CjcxApi(it).getAllScores() } }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
        return JwappApi(site).getGrade().withPreciseScores(precise)
    }

    override suspend fun campusCard(): CampusCardSource? = site(LoginType.CAMPUS_CARD)?.let { AppCampusCardSource(it) }

    override suspend fun fitnessSource(): FitnessSource? = site(LoginType.FITNESS)?.let { FitnessApi(it) }
}
