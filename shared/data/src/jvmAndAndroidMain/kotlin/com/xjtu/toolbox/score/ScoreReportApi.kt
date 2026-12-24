package com.xjtu.toolbox.score

import com.xjtu.toolbox.auth.SiteSession
import okhttp3.Request

/** JVM/Android 教务会话的成绩报表适配器。 */
class ScoreReportApi(site: SiteSession) {
    private val report = ScoreReportCore { url ->
        val request = Request.Builder().url(url).get().build()
        site.executeWithReAuth(request).use { it.body.string() }
    }

    suspend fun getReportedGrade(studentId: String, filterTerms: List<String>? = null): List<ReportedGrade> =
        report.getReportedGrade(studentId, filterTerms)
}
