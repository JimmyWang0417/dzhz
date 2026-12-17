package com.xjtu.toolbox.iclassface

import com.xjtu.toolbox.auth.IclassfaceSite
import kotlinx.coroutines.*
import kotlinx.datetime.LocalDate

/** `:shared:model` 的 [IclassfaceSource] 在 `:data` 里的实现（移动端与桌面共用） */
class AppIclassfaceSource(private val site: IclassfaceSite) : IclassfaceSource {

    private val api = IclassfaceApi(site)

    override suspend fun fetchRecords(date: LocalDate): List<CheckinRecord> =
        withContext(Dispatchers.IO) { api.fetchRecords(date) }
}
