package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.categoryOf
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * 年度手账里「那一刻」的几页：最晚的一夜、留在学校的节日、离校前最后一笔和回来第一顿。
 * 都按日期插进对应季节后面（见 `YearReportHtml`），一年读下来是一条时间线。
 *
 * 只说本机真记下的：刷卡精确到分钟就说分钟，盒子的使用只记了钟点就说「3 点多」，不编。
 */

/**
 * 这一年最晚的一夜。[clock] 是「3:12」（那晚刷了卡，精确到分钟）或「3 点多」（只记了几点打开过盒子）；
 * [where] 是那笔卡刷在哪；[examWeek] 落在期末那两周；[nights] 这一年过了零点还醒着的晚上一共几个。
 */
data class LateNight(val date: LocalDate, val clock: String, val where: String?, val examWeek: Boolean, val nights: Int)

/** 留在学校的节日（除夕、春节、中秋那天还在刷校园卡）。[line] 是那天的一句。 */
data class StayDay(val name: String, val date: LocalDate, val line: String)

/** 一次离校：走之前最后一笔，回来第一笔（[backMeal] 回来那笔是不是一顿饭）。 */
data class Trip(
    val label: String,
    val days: Int,
    val leaveDate: LocalDate,
    val leave: String,
    val backDate: LocalDate,
    val back: String,
    val backMeal: Boolean,
)

/** 除夕：农历，按年写死（和 [festivals] 的春节同一套来源）。 */
private val NEW_YEAR_EVE = mapOf(
    2026 to LocalDate(2026, 2, 16),
    2027 to LocalDate(2027, 2, 5),
    2028 to LocalDate(2028, 1, 25),
)

private fun Transaction.hm(): String? = time.drop(11).take(5).takeIf { it.length == 5 && it[2] == ':' }

/** "03:12" → "3:12"。 */
private fun String.clock() = trimStart('0').let { if (it.startsWith(":")) "0$it" else it }

private fun Transaction.isMeal() = categoryOf(this) == "餐饮"

/** 「12:10，在梧桐苑」。 */
private fun Transaction.at(): String = "${hm()?.clock().orEmpty()}，在${canteenOf(displayMerchant)}"

/** 每天打开过盒子的钟点（`hour:N` 那几行）。 */
internal fun usageHours(usageRows: List<Triple<LocalDate, String, Long>>): Map<LocalDate, Set<Int>> =
    usageRows.filter { it.second.startsWith("hour:") }.groupBy { it.first }
        .mapValues { (_, l) -> l.mapNotNull { it.second.removePrefix("hour:").toIntOrNull() }.toSet() }

/**
 * 这一年最晚的一夜：凌晨 0—3 点打开过盒子、或 4:30 前刷过卡的那些晚上里最晚的一个。
 * 同样晚的，刷了卡的那个优先（有分钟、有地点）。一个都没有就是 null。
 */
internal fun lateNight(hours: Map<LocalDate, Set<Int>>, txs: List<Transaction>, terms: List<KnownTerm>): LateNight? {
    class Cand(val date: LocalDate, val minutes: Int, val clock: String, val where: String?)
    val cands = buildList {
        hours.forEach { (d, hs) ->
            hs.filter { it in 0..3 }.maxOrNull()?.let { h -> add(Cand(d, h * 60, if (h == 0) "零点多" else "$h 点多", null)) }
        }
        txs.filter { it.amount < 0 }.forEach { tx ->
            val hm = tx.hm() ?: return@forEach
            if (hm >= "04:30") return@forEach
            val d = dateOf(tx.time) ?: return@forEach
            val m = hm.take(2).toInt() * 60 + hm.drop(3).toInt()
            add(Cand(d, m, hm.clock(), canteenOf(tx.displayMerchant).takeIf { it.isNotBlank() }))
        }
    }
    val best = cands.maxWithOrNull(compareBy<Cand>({ it.minutes }, { if (it.where != null) 1 else 0 })) ?: return null
    // 期末周：正常学期最后两周多一点（小学期没有期末周）
    val exam = terms.any { t -> !t.code.endsWith("-3") && best.date in t.endDate.minus(16, DateTimeUnit.DAY)..t.endDate }
    return LateNight(best.date, best.clock, best.where, exam, cands.map { it.date }.distinct().size)
}

/** 留在学校的节日：除夕、春节、中秋那天刷过校园卡的。 */
internal fun stayDays(year: Int, until: LocalDate, txs: List<Transaction>): List<StayDay> {
    val days = (listOfNotNull(NEW_YEAR_EVE[year]?.let { "除夕" to it }) +
        festivals(year).filter { it.first == "春节" || it.first == "中秋" })
        .filter { it.second <= until }.sortedBy { it.second }
    val byDay = txs.filter { it.amount < 0 }.groupBy { dateOf(it.time) }
    return days.mapNotNull { (name, d) ->
        val day = byDay[d].orEmpty().sortedBy { it.time }
        if (day.isEmpty()) return@mapNotNull null
        val meals = day.filter { it.isMeal() }
        // 晚饭：16 点以后的最后一顿；没有就随便哪一顿；一顿都没吃就说刷了卡
        val dinner = meals.lastOrNull { (it.hm() ?: "") >= "16:00" }
        val meal = dinner ?: meals.lastOrNull()
        val line = when {
            name == "除夕" && dinner != null -> "${dinner.at()}吃了年夜饭"
            name == "春节" && meal != null -> "大年初一也在学校，${meal.at()}吃了一顿"
            name == "中秋" && dinner != null -> "${dinner.at()}吃了晚饭"
            meal != null -> "${meal.at()}吃了一顿"
            else -> "${day.last().at()}刷了一笔卡"
        }
        StayDay(name, d, line)
    }
}

/**
 * 寒假、暑假、国庆各取最长的一次离校（连着一周以上没刷卡，见 [YearCard.awayStretches]），
 * 接上走之前最后一笔和回来第一笔。别的时候的空档多半是本机缺了流水，不说。
 */
internal fun trips(stretches: List<Pair<LocalDate, Int>>, txs: List<Transaction>): List<Trip> {
    val byDay = txs.filter { it.amount < 0 }.groupBy { dateOf(it.time) }
    fun label(start: LocalDate) = when {
        start.monthNumber in 1..2 -> "寒假"
        start.monthNumber in 7..8 || start.monthNumber == 6 && start.dayOfMonth >= 20 -> "暑假"
        start.monthNumber == 10 && start.dayOfMonth <= 3 || start.monthNumber == 9 && start.dayOfMonth >= 28 -> "国庆"
        else -> null
    }
    return stretches.mapNotNull { (start, n) -> label(start)?.let { Triple(it, start, n) } }
        .groupBy { it.first }.mapNotNull { (_, l) -> l.maxByOrNull { it.third } }
        .mapNotNull { (label, start, n) ->
            val leaveDate = start.minus(1, DateTimeUnit.DAY)
            val backDate = start.plus(n, DateTimeUnit.DAY)
            val leave = byDay[leaveDate]?.maxByOrNull { it.time } ?: return@mapNotNull null
            val back = byDay[backDate]?.minByOrNull { it.time } ?: return@mapNotNull null
            Trip(label, n, leaveDate, leave.at(), backDate, back.at(), back.isMeal())
        }.sortedBy { it.leaveDate }
}

/** 吃得最多的那个窗口：要比食堂名更具体（「梧桐苑二楼 03 窗口」而不只是「梧桐苑」），也要去得够多。 */
internal fun topWindow(meals: List<Transaction>): Pair<String, Int>? =
    meals.groupingBy { it.displayMerchant.trim() }.eachCount()
        .filterKeys { it.isNotBlank() && it != canteenOf(it) }
        .maxByOrNull { it.value }?.toPair()?.takeIf { it.second >= 8 }
