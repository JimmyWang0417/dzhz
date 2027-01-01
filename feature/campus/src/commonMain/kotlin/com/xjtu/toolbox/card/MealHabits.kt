package com.xjtu.toolbox.card

import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import kotlinx.serialization.Serializable
import kotlin.math.abs

private const val WEEKS = 3
private const val LEAST_DINNERS = 5
private val BREAKFAST = 5 * 60 until 10 * 60
private val DINNER = 16 * 60 + 30 until 22 * 60

/** 明摆着不是吃饭的。其余的都算吃了：档口认不出来时，宁可少提醒。 */
private val NOT_FOOD = setOf("洗浴", "水电", "学习", "洗衣", "交通", "医疗", "充值") // l10n-ignore

/** 刷过卡的一天：吃没吃早饭，几点吃的晚饭（一天里的第几分钟，没吃是 null）。 */
@Serializable
data class MealDay(val day: String, val breakfast: Boolean, val dinner: Int? = null)

/**
 * 把新取到的 [transactions] 并进记着的 [saved]，只留 [today] 之前三周和当天。
 * 取回来的最早一天可能只有半天，所以同一天两边都算数，不拿新的盖掉旧的。
 */
fun mergeMealDays(saved: List<MealDay>, transactions: List<Transaction>, today: LocalDate): List<MealDay> {
    val since = today.minus(WEEKS, DateTimeUnit.WEEK).toString()
    val fresh = transactions.filter { it.amount < 0 && it.time.length >= 10 }.groupBy { it.time.take(10) }.map { (day, spent) ->
        // 凌晨的钟点会算成 24 点以后，落不进这两段
        val eaten = spent.filter { categoryOf(it) !in NOT_FOOD }.mapNotNull(MealReport::clockOf)
        MealDay(day, eaten.any { it in BREAKFAST }, eaten.filter { it in DINNER }.minOrNull())
    }
    return (saved + fresh).filter { it.day in since..today.toString() }.groupBy { it.day }.map { (day, same) ->
        MealDay(day, same.any { it.breakfast }, same.mapNotNull { it.dinner }.minOrNull())
    }.sortedBy { it.day }
}

/** 习惯从 [today] 之前的日子里算，今天吃没吃看今天那条。 */
fun mealFactsOf(days: List<MealDay>, today: LocalDate, checkedAt: LocalDateTime?): MealFacts {
    val (now, before) = days.partition { it.day == today.toString() }
    val dinners = before.mapNotNull { it.dinner }.sorted()
    return MealFacts(
        cardDays = before.size,
        breakfastDays = before.count { it.breakfast },
        usualDinner = dinners.takeIf { it.size >= LEAST_DINNERS }?.let { it[it.size / 2] },
        hadBreakfast = now.any { it.breakfast },
        hadDinner = now.any { it.dinner != null },
        lastUsed = days.maxOfOrNull { it.day }?.let { LocalDate.parse(it) },
        checkedAt = checkedAt,
    )
}

private const val WAIT_MS = 60 * 60_000L

/** 一分钱以内算相等：安卓存余额用的是单精度。 */
private const val CENT = 0.011

/**
 * 本机记着的三餐，和流水跟没跟上余额，按账号存一份。
 * 学校的流水可能比余额慢：刚付完钱，余额已经扣了，流水里还没有这一笔，这时不能说没吃。
 */
@Serializable
data class MealLog(
    val days: List<MealDay> = emptyList(),
    /** 流水对得上的那次余额；没对过是 null。 */
    val balance: Double? = null,
    /** 那时见过的流水，只记 [since] 那天起的。 */
    val seen: Set<String> = emptySet(),
    val since: String = "",
    /** 从什么时候起余额变了、流水还没对上；对得上是 0。 */
    val waitingSince: Long = 0L,
    /** 等着的时候余额是多少；又变了就重新等。 */
    val waitingBalance: Double? = null,
    /** 流水最近一次确认是新的；0 是没有。 */
    val checkedAt: Long = 0L,
) {
    /** 查了一次余额。[transactions] 是一起取到的流水，没取或没取到是 null；先到的旧流水、补传的旧流水都认得出来。 */
    fun noted(balance: Double, transactions: List<Transaction>?, nowMs: Long): MealLog {
        val today = campusDateTimeOf(nowMs).date
        if (transactions == null) {
            val unspent = this.balance != null && near(this.balance, balance)
            return if (unspent && waitingSince == 0L) copy(checkedAt = if (checkedAt > 0L) nowMs else 0L) else waiting(balance, nowMs)
        }
        val merged = copy(days = mergeMealDays(days, transactions, today))
        val arrived = transactions.filter { it.time.take(10) >= since && it.uniqueKey() !in seen }
        val settled = this.balance == null || near(this.balance + arrived.sumOf { it.amount }, balance) ||
            waitingBalance != null && near(waitingBalance, balance) && nowMs - waitingSince >= WAIT_MS
        if (!settled) return merged.waiting(balance, nowMs)
        // 只记这几天的就够对账；这次取的区间更短时，从取到的那天记起
        val from = maxOf(today.minus(2, DateTimeUnit.DAY).toString(), transactions.minOfOrNull { it.time.take(10) } ?: today.toString())
        return merged.copy(
            balance = balance, since = from, waitingSince = 0L, waitingBalance = null, checkedAt = nowMs,
            seen = transactions.filter { it.time.take(10) >= from }.mapTo(mutableSetOf()) { it.uniqueKey() },
        )
    }

    private fun near(a: Double, b: Double) = abs(a - b) < CENT

    private fun waiting(balance: Double, nowMs: Long): MealLog {
        val same = waitingBalance != null && near(waitingBalance, balance)
        return copy(waitingSince = if (same) waitingSince else nowMs, waitingBalance = balance, checkedAt = 0L)
    }

    /** [saved] 是存着的整份流水，补上记录里还没有的早些日子。流水没确认过是新的时 null。 */
    fun facts(saved: List<Transaction>, today: LocalDate): MealFacts? =
        if (checkedAt == 0L) null else mealFactsOf(mergeMealDays(days, saved, today), today, campusDateTimeOf(checkedAt))
}
