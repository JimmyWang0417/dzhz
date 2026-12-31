package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.datetime.LocalDate

/** 缓存放在内存里、联网取数一律取不到的环境。 */
internal class FakeTermReportEnv(var home: HomeStat? = null) : TermReportEnv {
    private val store = object : ScheduleCacheStore {
        val map = HashMap<String, String>()
        override fun readJson(key: String, ttlMs: Long) = map[key]
        override fun writeJson(key: String, json: String) { map[key] = json }
        override fun readJsonStale(key: String) = map[key]
        override fun dropJson(key: String) { map.remove(key) }
        override fun ageMsOfJson(key: String): Long? = if (key in map) 0L else null
    }
    override fun cache(account: String?): ScheduleCacheStore = store
    override fun reports(account: String?): ReportFiles = error("用不到")
    override suspend fun customCourseCount(account: String?, termCode: String) = 0
    override fun fitness(account: String?) = home
    override fun saveFitness(stat: HomeStat, account: String?) { home = stat }
    override fun installDate(): LocalDate? = null
    override fun majorHistory(account: String?): List<TermMajorRecord> = emptyList()
    override suspend fun cardSnapshot(account: String?): CampusCardSnapshot? = null
    override suspend fun jwxt() = null
    override suspend fun cacheSchedule(jwxt: JwxtScheduleSource, cache: ScheduleCacheStore, termCode: String, isCurrent: () -> Boolean) = Unit
    override suspend fun attendance() = null
    override suspend fun scores() = null
    override suspend fun campusCard() = null
    override suspend fun fitnessSource() = null
}
