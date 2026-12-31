package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SessionExpiredException
import com.xjtu.toolbox.score.ReportedGrade
import com.xjtu.toolbox.score.ScoreReportApi
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * 成绩页的两路上游：移动教务出成绩，教务补精确分和报表。
 *
 * @param jwapp 移动教务。进页面前已经登过，这里只取不登。
 * @param openJwxt 教务只是补充，用到时静默登，不为它弹验证码。
 * @param studentId 报表要的学号。
 */
class AppJwappScoreSource internal constructor(
    private val jwapp: () -> SiteChannel,
    private val openJwxt: suspend () -> SiteChannel,
    private val studentId: () -> String?,
) : JwappScoreSource, JwxtScoreSupplement {
    private var precise: Pair<SiteChannel, CjcxApi>? = null

    override suspend fun getGrade(termCode: String?): List<TermScore> =
        withContext(Dispatchers.IO) { JwappApi(jwapp()).getGrade(termCode) }

    override suspend fun getScoreDetail(courseId: String): ScoreDetail =
        withContext(Dispatchers.IO) { JwappApi(jwapp()).getDetail(courseId) }

    /** 错误页「重试」时先强制重登一次。 */
    override suspend fun reAuthenticate() {
        precise = null
        jwapp().ensureLogin(force = true, userInitiated = true)
    }

    override suspend fun preciseScores(): List<CjcxScore> = withContext(Dispatchers.IO) {
        val site = openJwxt()
        // 同一份会话留着，应用首页五分钟内不用再预热
        val api = precise?.takeIf { it.first === site }?.second ?: CjcxApi(site).also { precise = site to it }
        api.getAllScores()
    }

    override suspend fun reportedGrades(): List<ReportedGrade> {
        val text = SharedDataStrings.current
        val id = studentId()?.trim().orEmpty()
        if (id.isEmpty()) throw SessionExpiredException(text.jwxtSiteName, text.jwxtStudentIdMissing)
        return ScoreReportApi(openJwxt()).getReportedGrade(id)
    }
}
