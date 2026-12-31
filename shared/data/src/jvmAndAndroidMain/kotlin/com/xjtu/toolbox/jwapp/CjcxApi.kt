// l10n-ignore-file
package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeQuery
import okhttp3.FormBody
import okhttp3.Request

/** JWXT 精确成绩查询的 SiteSession 入口。 */
class CjcxApi(private val site: SiteSession) {

    private val core = CjcxApiCore { url, form, headers ->
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
            if (form != null) {
                val body = FormBody.Builder().apply {
                    form.forEach { (name, value) -> add(name, value) }
                }.build()
                post(body)
            }
        }.build()

        site.executeQuery(request).use { response ->
            if (form == null) {
                ""
            } else {
                if (!response.isSuccessful) throw RuntimeException("xscjcx.do HTTP ${response.code}")
                response.body?.string() ?: throw RuntimeException("空响应")
            }
        }
    }

    /** 获取全部有效成绩（自动分页） */
    suspend fun getAllScores(): List<CjcxScore> = core.getAllScores()
}
