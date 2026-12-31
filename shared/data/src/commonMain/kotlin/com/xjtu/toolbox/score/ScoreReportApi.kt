package com.xjtu.toolbox.score

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.read
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** 教务的成绩报表：没评教的课在移动教务里不出分，这里有。 */
class ScoreReportApi(site: SiteChannel) {
    private val report = ScoreReportCore { url -> site.read(CasRequest(url)).text }

    suspend fun getReportedGrade(studentId: String, filterTerms: List<String>? = null): List<ReportedGrade> =
        withContext(Dispatchers.IO) { report.getReportedGrade(studentId, filterTerms) }
}

fun scoreReportSource(site: SiteChannel, studentId: String): ScoreReportSource = object : ScoreReportSource {
    private val api = ScoreReportApi(site)
    override suspend fun grades(): List<ReportedGrade> = api.getReportedGrade(studentId)
}
