package com.xjtu.toolbox.jiaocai

import com.xjtu.toolbox.auth.SiteSession
import okhttp3.Request

class JiaocaiApi(site: SiteSession) {
    private val core = JiaocaiApiCore { url, headers, _ ->
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
        }.build()
        site.executeWithReAuth(request).use { it.body?.string().orEmpty() }
    }

    suspend fun search(keyword: String, page: Int = 1, pageSize: Int = 20): List<JiaocaiBook> =
        core.search(keyword, page, pageSize)

    suspend fun fetchSsno(book: JiaocaiBook): String? = core.fetchSsno(book)
}
