package com.xjtu.toolbox.jiaocai

import kotlinx.coroutines.IO
import com.xjtu.toolbox.auth.SiteChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** `:shared:model` 的 [JiaocaiSource] 在 `:data` 里的实现（各端共用） */
class AppJiaocaiSource(site: SiteChannel) : JiaocaiSource {

    private val api = JiaocaiApi(site)

    override suspend fun search(keyword: String): List<JiaocaiBook> =
        withContext(Dispatchers.IO) { api.search(keyword) }

    override suspend fun fetchSsno(book: JiaocaiBook): String? =
        withContext(Dispatchers.IO) { api.fetchSsno(book) }
}
