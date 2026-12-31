package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeQuery
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 移动教务的 SiteSession 入口。 */
class JwappApi(private val site: SiteSession) {

    private val core = JwappApiCore { url, json, headers ->
        val request = authenticatedRequest(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
            if (json != null) {
                post(json.toRequestBody(headers["Content-Type"]?.toMediaType()))
            }
        }
        execute(request)
    }

    internal fun authenticatedRequest(url: String): Request.Builder =
        Request.Builder().url(url)

    internal suspend fun execute(request: Request.Builder): String =
        site.executeQuery(request.build()).use { response ->
            response.body.string()
        }

    suspend fun getGrade(termCode: String? = null): List<TermScore> = core.getGrade(termCode)

    suspend fun getDetail(courseId: String): ScoreDetail = core.getDetail(courseId)

    suspend fun getCurrentTerm(): String = core.getCurrentTerm()

    suspend fun getTermList(): List<Pair<String, String>> = core.getTermList()
}
