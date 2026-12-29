package com.xjtu.toolbox.ywtb

import com.xjtu.toolbox.auth.SiteSession
import okhttp3.Request

class YwtbApi(private val site: SiteSession) {
    suspend fun getUserInfo(): UserInfo {
        val request = Request.Builder().url(YwtbProfile.URL).apply {
            YwtbProfile.headers.forEach { (key, value) -> header(key, value) }
        }.get().build()
        return site.executeWithReAuth(request).use { response ->
            YwtbProfile.parse(response.code, response.body?.string() ?: throw RuntimeException("空响应")) // l10n-ignore
        }
    }
}
