package com.xjtu.toolbox.card

import com.xjtu.toolbox.campus.l10n.CampusStrings
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.math.roundToInt

/**
 * 首页头卡的一句饭点推荐（纯本地，不发请求）：饭点内从近 20 天的餐饮流水里，挑这一顿常去、
 * 且近两天没去过的档口；没有数据或不在饭点返回 null。
 */
fun mealHomeHint(transactions: List<Transaction>, today: LocalDate, hour: Int): String? {
    val strings = CampusStrings.current
    val (slot, hours) = when (hour) {
        in 11..13 -> strings.cardHomeHintLunch to 11..13
        in 17..19 -> strings.cardHomeHintDinner to 17..19
        else -> return null
    }
    val since = today.minus(20, DateTimeUnit.DAY).toString()
    val recent = today.minus(2, DateTimeUnit.DAY).toString()
    val meals = transactions.filter { it.amount < 0 && it.time.take(10) >= since && categoryOf(it) == "餐饮" } // l10n-ignore
    val pick = meals.groupBy { it.displayMerchant.ifBlank { MealReport.canteenOf(it) ?: "" } }
        .filterKeys { it.isNotBlank() }
        .mapNotNull { (place, txs) ->
            val inSlot = txs.count { MealReport.clockOf(it)?.let { m -> m / 60 in hours } == true }
            // 这一顿没去过、或近两天刚吃过的不推，让它轮换
            if (inSlot == 0 || txs.any { it.time.take(10) >= recent }) null
            else Triple(place, inSlot, txs.sumOf { -it.amount } / txs.size)
        }
        .maxByOrNull { it.second } ?: return null
    val avg = (pick.third * 10).roundToInt() / 10.0
    return strings.cardHomeHintText(slot, pick.first, avg)
}
