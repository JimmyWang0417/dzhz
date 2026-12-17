package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.LocalDate

/** 学籍里的年级（入学年份，如 2023）和学制年数（4、5、8…）。 */
data class StudentYears(val grade: Int, val schoolingYears: Int)

/** 学期总结里一次专业变化的原始记录。 */
data class TermMajorRecord(val at: Long, val profession: String, val department: String = "")

/** 统计只依赖账号读模型、公开校历和已有存档。 */
interface ReportAnalysisEnv {
    val reportAccountId: String?
    val reportAccountType: AccountType
    val reportDispatcher: CoroutineDispatcher get() = Dispatchers.Default

    fun cache(account: String?): ScheduleCacheStore

    suspend fun customCourseCount(account: String?, termCode: String): Int

    fun fitness(account: String?): HomeStat?

    fun installDate(): LocalDate?

    fun majorHistory(account: String?): List<TermMajorRecord>

    suspend fun cardSnapshot(account: String?): CampusCardSnapshot?

    fun studentYears(account: String?): StudentYears? = null

    fun birthday(account: String?): LocalDate? = null

    suspend fun refreshStudentYears(account: String?): StudentYears? = null

    fun rememberedReportTerms(): List<KnownTerm>

    suspend fun reportTerms(history: Boolean): List<KnownTerm>

    suspend fun projectStory(refresh: Boolean): ProjectStory?

    fun termMeta(account: String?, code: String): TermReportMeta?
}

internal fun <T> MutableMap<T, Int>.addReportCount(key: T, count: Int) {
    this[key] = (this[key] ?: 0) + count
}
