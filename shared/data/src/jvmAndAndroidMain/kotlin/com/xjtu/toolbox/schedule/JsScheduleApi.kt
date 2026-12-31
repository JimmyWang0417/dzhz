package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeQuery
import com.xjtu.toolbox.auth.toOkHttpRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class JsScheduleApi(private val site: SiteSession) {
    private val core = JsScheduleCore { request ->
        site.executeQuery(request.toOkHttpRequest()).use { response ->
            withContext(Dispatchers.IO) { response.code to response.body.string() }
        }
    }

    suspend fun getSchedule(termCode: String): List<CourseItem> = core.getSchedule(termCode)
}
