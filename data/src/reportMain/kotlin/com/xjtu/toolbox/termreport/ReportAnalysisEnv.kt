// l10n-ignore-file — 教务档案中的字段名。
package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.profile.StudentInfoDoc
import com.xjtu.toolbox.profile.StudentFieldLevel
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.LocalDate

/** 学籍里的年级（入学年份，如 2023）和学制年数（4、5、8…）。 */
data class StudentYears(val grade: Int, val schoolingYears: Int)

/** Sports and reports use the same complete record. Never mix fields from two profiles. */
fun cachedStudentYears(
    profile: HelloProfile?,
    isCurrent: () -> Boolean = { true },
    publicDoc: () -> StudentInfoDoc?,
): StudentYears? {
    if (!isCurrent()) return null
    val years = if (profile != null && profile.grade in 1990..2100 && profile.schoolingLen > 0) {
        StudentYears(profile.grade, profile.schoolingLen)
    } else {
        val fields = publicDoc()?.parts.orEmpty().filterNot { it.restricted }
            .flatMap { it.rows.flatten() }.filter { it.level == StudentFieldLevel.PUBLIC }
        fun num(caption: String) = fields.firstOrNull { caption in it.caption }?.value
            ?.let { Regex("""\d+""").find(it)?.value?.toIntOrNull() }
        val grade = num("年级")?.takeIf { it in 1990..2100 } ?: return null
        val len = num("学制")?.takeIf { it in 1..10 } ?: return null
        StudentYears(grade, len)
    }
    return years.takeIf { isCurrent() }
}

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
