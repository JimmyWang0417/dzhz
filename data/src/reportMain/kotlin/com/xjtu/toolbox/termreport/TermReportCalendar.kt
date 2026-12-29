// l10n-ignore-file — 与教务、历史缓存一致的学期标准名称。
package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.attendance.TermCodeMapper
import com.xjtu.toolbox.calendar.SchoolTerm
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/** 校历里见过的学期，记在本机：换学年后校历可能不再列上学期，总结也不能跟着丢。 */
@Serializable
data class KnownTerm(val code: String, val name: String, val start: String, val end: String, val weeks: Int) {
    val startDate get() = LocalDate.parse(start)
    /** 全部教学周过完的那天：校历结束日与「开学 + 周数」取较晚的（常规 18–19 周，小学期 4 周）。 */
    val endDate get() = LocalDate.parse(end)
}

/** [ended]：最近一个所有周都已过完的学期；[current]：今天所在的学期及第几周；[allEnded]：所有已结束学期（新在前）。 */
data class TermStatus(
    val ended: KnownTerm?,
    val current: Pair<KnownTerm, Int>?,
    val allEnded: List<KnownTerm> = listOfNotNull(ended),
)

/**
 * 往年的学期：校历接口只给当前学年，过去的学年写死在这里（开学日、周数都是教务给的值），
 * 和 [YearEvents] 一样每年年底追加上一学年。所有人一样，不看个人缓存、不用联网。
 * 2025 秋季学期留着给年度手账算 1 月的课，往期列表从 [HISTORY_FLOOR] 开始。
 */
internal val BUILTIN_TERMS: List<KnownTerm> = listOf(
    builtinTerm("2025-2026-1", LocalDate(2025, 9, 8), 19),
    builtinTerm("2025-2026-2", LocalDate(2026, 3, 2), 18),
    builtinTerm("2025-2026-3", LocalDate(2026, 7, 6), 4),
)

private fun builtinTerm(code: String, start: LocalDate, weeks: Int) =
    KnownTerm(code, reportTermName(code), start.toString(), start.plus(weeks * 7 - 1, DateTimeUnit.DAY).toString(), weeks)

/** 往期列表最早列到哪个学期：盒子 2026 年 2 月诞生，春季学期是第一个有盒子记录的学期。 */
internal const val HISTORY_FLOOR = "2025-2026-2"

private val teachingTerm = Regex("""^\d{4}-\d{4}-[123]$""")

class TermReportCalendar(
    private val store: KeyValueStore,
    private val fetchTerms: suspend () -> List<SchoolTerm>,
) {
    private fun read(key: String): List<KnownTerm> = runCatching {
        AppJson.decodeFromString<List<KnownTerm>>(store.getString(key) ?: "[]")
    }.getOrDefault(emptyList())

    fun rememberedTerms(): List<KnownTerm> = read("terms")

    fun cachedReportTerm(code: String): KnownTerm? =
        rememberedTerms().firstOrNull { it.code == code }
            ?: BUILTIN_TERMS.firstOrNull { it.code == code }
            ?: read("resolved").firstOrNull { it.code == code }

    suspend fun knownTerms(): List<KnownTerm> {
        val remembered = rememberedTerms()
        val source = try {
            fetchTerms()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        val fetched = source.mapNotNull { t ->
            val code = TermCodeMapper.termCodeOf(t.yearName, t.termName).ifBlank { return@mapNotNull null }
            val weeksEnd = t.startDate.plus(t.totalWeeks * 7 - 1, DateTimeUnit.DAY)
            KnownTerm(code, t.termName, t.startDate.toString(), maxOf(t.endDate, weeksEnd).toString(), t.totalWeeks)
        }
        val all = (remembered.filter { r -> fetched.none { it.code == r.code } } + fetched).sortedBy { it.start }.takeLast(16)
        if (fetched.isNotEmpty()) store.putString("terms", AppJson.encodeToString(all))
        return all
    }

    suspend fun knownTermsWithHistory(base: List<KnownTerm>? = null): List<KnownTerm> {
        val calendar = base ?: knownTerms()
        val extra = (BUILTIN_TERMS + read("resolved"))
            .filter { e -> calendar.none { it.code == e.code } }.distinctBy { it.code }
        return (calendar + extra).filter { teachingTerm.matches(it.code) }.sortedBy { it.start }
    }

    fun rememberResolved(t: KnownTerm) {
        if (!teachingTerm.matches(t.code)) return
        val all = (read("resolved").filter { it.code != t.code } + t).sortedBy { it.start }.takeLast(16)
        runCatching { store.putString("resolved", AppJson.encodeToString(all)) }
    }

    suspend fun status(today: LocalDate, history: Boolean): TermStatus {
        val all = knownTerms()
        val candidates = if (history) {
            knownTermsWithHistory(all).filter { it.code >= HISTORY_FLOOR && !it.code.endsWith("-3") }
        } else all
        return reportStatusFor(today, all, candidates)
    }
}

/** 首页本地预览和校历刷新共用学期结束日与周次判定。历史列表不改变首页的最近学期。 */
internal fun reportStatusFor(
    today: LocalDate, terms: List<KnownTerm>, candidates: List<KnownTerm> = terms,
): TermStatus {
    val current = terms.firstOrNull { today >= it.startDate && today <= it.endDate }
    return TermStatus(
        ended = terms.filter { it.endDate < today }.maxByOrNull { it.start },
        current = current?.let { it to ((today.toEpochDays() - it.startDate.toEpochDays()) / 7 + 1).toInt() },
        allEnded = candidates.filter { it.endDate < today }.sortedByDescending { it.start },
    )
}

/** 学期码 → 中文名：「2025-2026-2」→「2025-2026学年第二学期」。 */
internal fun reportTermName(code: String): String {
    val parts = code.split('-')
    if (parts.size != 3) return code
    val n = when (parts[2]) { "1" -> "一"; "2" -> "二"; "3" -> "三"; else -> parts[2] }
    return "${parts[0]}-${parts[1]}学年第${n}学期"
}

/** 「2025-2026-1」→「2025-2026 第一学期」。 */
fun termLabel(code: String): String {
    val year = code.substringBeforeLast('-')
    return when (code.substringAfterLast('-')) {
        "1" -> "$year 第一学期"
        "2" -> "$year 第二学期"
        "3" -> "$year 小学期"
        else -> code
    }
}
