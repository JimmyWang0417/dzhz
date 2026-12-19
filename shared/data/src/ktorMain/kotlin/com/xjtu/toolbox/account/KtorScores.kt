package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.degree.*
import com.xjtu.toolbox.jwapp.*
import com.xjtu.toolbox.schedule.*

/** Bind both campus sites to the owner of the screen, including optional enrichment. */
internal class KtorScores(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val interactive: Boolean = true,
    private val preciseInteractive: Boolean = true,
) : JwappScoreSource, JwxtPreciseScores {
    private val mobile = JwappApiCore { url, json, _ ->
        accounts.withAccount(epoch) { it.readScores(url, requireNotNull(json), interactive) }
    }
    private val precise = CjcxApiCore { url, form, headers ->
        // FormDataContent sets the content type from the form, including empty POSTs.
        val request = CasRequest(url, headers - "Content-Type", form?.toList())
        accounts.withAccount(epoch) { it.requestJwxt(request, interactive = preciseInteractive) }
    }

    override suspend fun getGrade(termCode: String?) = mobile.getGrade(termCode)
    override suspend fun getScoreDetail(courseId: String) = mobile.getDetail(courseId)
    override suspend fun preciseScores() = precise.getAllScores()
    override suspend fun reAuthenticate() = accounts.withAccount(epoch) {
        precise.invalidate()
        it.refreshScoreLogin()
    }
}

internal fun KtorAccounts.degree(
    epoch: Long, source: JwxtScheduleSource, cache: ScheduleCacheStore,
): DegreeSource = AppDegreeSourceCore(
    request = DegreeJwxtRequest { url, form, headers ->
        withAccount(epoch) { it.requestJwxt(CasRequest(url, headers, form?.toList()), interactive = true) }
    },
    grades = { KtorScores(this, epoch, interactive = true).getGrade(null).degreeGrades() },
    currentCourses = { withAccount(epoch) { owner ->
        val current = { ownsSession(epoch, owner.account.accountId) }
        collectDegreeCurrentCourses(
            currentTerm = { ScheduleCache.readCurrentTerm(cache) },
            loadCourses = { term ->
                val code = term ?: ScheduleCache.readCurrentTerm(cache)
                    ?: source.currentTerm().also { if (current()) ScheduleCache.writeCurrentTerm(cache, it) }
                ScheduleCache.readCourses(cache, code, rememberCourseNames = false)
                    ?: fetchSchedule(epoch, source, code, false, current).courses.also {
                        if (current()) ScheduleCache.writeRawCourses(cache, code, it)
                    }
            },
        )
    } },
)
