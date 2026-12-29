// l10n-ignore-file
package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.readScores
import com.xjtu.toolbox.auth.refreshScoreLogin
import com.xjtu.toolbox.degree.AppDegreeSourceCore
import com.xjtu.toolbox.degree.DegreeJwxtRequest
import com.xjtu.toolbox.degree.DegreeSource
import com.xjtu.toolbox.degree.collectDegreeCurrentCourses
import com.xjtu.toolbox.degree.degreeGrades
import com.xjtu.toolbox.jwapp.CjcxApiCore
import com.xjtu.toolbox.jwapp.JwappApiCore
import com.xjtu.toolbox.jwapp.JwappScoreSource
import com.xjtu.toolbox.jwapp.JwxtScoreSupplement
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.SourceSchedule
import com.xjtu.toolbox.score.ScoreReportCore

/** 将移动教务与教务精确成绩接口绑定到当前账号会话。 */
internal class KtorScores(
    private val session: CampusSession,
    private val interactive: Boolean = true,
    private val preciseInteractive: Boolean = true,
) : JwappScoreSource, JwxtScoreSupplement {
    private val mobile = JwappApiCore { url, json, _ ->
        session.readScores(url, requireNotNull(json), interactive)
    }
    private val precise = CjcxApiCore { url, form, headers ->
        // FormDataContent 会按表单内容生成 Content-Type（含空表单 POST）。
        val request = CasRequest(url, headers - "Content-Type", form?.toList())
        session.requestJwxt(request, interactive = preciseInteractive)
    }

    override suspend fun getGrade(termCode: String?) = mobile.getGrade(termCode)
    override suspend fun getScoreDetail(courseId: String) = mobile.getDetail(courseId)
    override suspend fun preciseScores() = precise.getAllScores()
    override suspend fun reportedGrades() = session.inSession {
        val studentId = session.account.accountId.trim()
        check(studentId.isNotEmpty()) { "未获取到学号" }
        ScoreReportCore { url ->
            session.requestJwxt(CasRequest(url), interactive = false)
        }.getReportedGrade(studentId)
    }

    override suspend fun reAuthenticate() = session.inSession {
        precise.invalidate()
        session.refreshScoreLogin()
    }
}

/** 绑定账号代次的成绩数据源工厂（供鸿蒙端与跨账号测试复用）。 */
internal class KtorAccountScores(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val interactive: Boolean = true,
    private val preciseInteractive: Boolean = true,
) : JwappScoreSource, JwxtScoreSupplement {
    override suspend fun getGrade(termCode: String?) = accounts.withAccount(epoch) {
        KtorScores(it, interactive, preciseInteractive).getGrade(termCode)
    }

    override suspend fun getScoreDetail(courseId: String) = accounts.withAccount(epoch) {
        KtorScores(it, interactive, preciseInteractive).getScoreDetail(courseId)
    }

    override suspend fun preciseScores() = accounts.withAccount(epoch) {
        KtorScores(it, interactive, preciseInteractive).preciseScores()
    }

    override suspend fun reportedGrades() = accounts.withAccount(epoch) {
        KtorScores(it, interactive, preciseInteractive).reportedGrades()
    }

    override suspend fun reAuthenticate() = accounts.withAccount(epoch) {
        KtorScores(it, interactive, preciseInteractive).reAuthenticate()
    }
}

internal fun KtorScores(
    accounts: KtorAccounts,
    epoch: Long,
    interactive: Boolean = true,
    preciseInteractive: Boolean = true,
): KtorAccountScores = KtorAccountScores(accounts, epoch, interactive, preciseInteractive)

/** 基于当前 [CampusSession] 构建培养方案数据源。 */
internal fun CampusSession.degree(
    source: JwxtScheduleSource,
    cache: ScheduleCacheStore,
    isCurrent: () -> Boolean,
    fetchSchedule: suspend (term: String) -> SourceSchedule,
    interactive: Boolean = true,
): DegreeSource = AppDegreeSourceCore(
    request = DegreeJwxtRequest { url, form, headers ->
        requestJwxt(CasRequest(url, headers, form?.toList()), interactive = interactive)
    },
    grades = {
        KtorScores(this, interactive = interactive, preciseInteractive = interactive)
            .getGrade(null)
            .degreeGrades()
    },
    currentCourses = {
        inSession {
            collectDegreeCurrentCourses(
                currentTerm = { ScheduleCache.readCurrentTerm(cache) },
                loadCourses = { term -> loadDegreeCourses(source, cache, term, isCurrent, fetchSchedule) },
            )
        }
    },
)

/** 基于 [KtorAccounts] 与会话代次构建培养方案数据源。 */
internal fun KtorAccounts.degree(
    epoch: Long,
    source: JwxtScheduleSource,
    cache: ScheduleCacheStore,
    interactive: Boolean = true,
): DegreeSource = AppDegreeSourceCore(
    request = DegreeJwxtRequest { url, form, headers ->
        withAccount(epoch) { it.requestJwxt(CasRequest(url, headers, form?.toList()), interactive = interactive) }
    },
    grades = {
        KtorScores(this, epoch, interactive = interactive, preciseInteractive = interactive)
            .getGrade(null)
            .degreeGrades()
    },
    currentCourses = {
        withAccount(epoch) { owner ->
            val current = { ownsSession(epoch, owner.account.accountId) }
            collectDegreeCurrentCourses(
                currentTerm = { ScheduleCache.readCurrentTerm(cache) },
                loadCourses = { term ->
                    loadDegreeCourses(source, cache, term, current) { code ->
                        SourceSchedule(fetchSchedule(epoch, source, code, false, current).courses)
                    }
                },
            )
        }
    },
)

private suspend fun loadDegreeCourses(
    source: JwxtScheduleSource,
    cache: ScheduleCacheStore,
    term: String?,
    isCurrent: () -> Boolean,
    fetchSchedule: suspend (term: String) -> SourceSchedule,
) = (term ?: ScheduleCache.readCurrentTerm(cache)
    ?: source.currentTerm().also { if (isCurrent()) ScheduleCache.writeCurrentTerm(cache, it) }).let { code ->
    ScheduleCache.readCourses(cache, code, rememberCourseNames = false)
        ?: (try { fetchSchedule(code).courses } catch (e: com.xjtu.toolbox.schedule.ScheduleChangesMissing) { e.courses }).also { if (isCurrent()) ScheduleCache.writeRawCourses(cache, code, it) }
}
