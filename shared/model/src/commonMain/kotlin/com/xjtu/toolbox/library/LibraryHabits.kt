package com.xjtu.toolbox.library

import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

/**
 * 从本机攒下的预约卡（[LibraryLog]）算出来的习惯。只数有把握的：哪天去过、坐哪里、违约几次。
 * 记录是 App 刷新页面时顺手记的，到馆和离开的时刻不准，所以不算待了多久。
 */
class LibraryHabits(
    /** 去过的天数。 */
    val days: Int,
    val bookings: Int,
    val missed: Int,
    /** 坐过的座位，次数多的在前，次数一样时最近坐过的在前。 */
    val seats: List<Seat>,
    /** 去过的区域和次数，多的在前。 */
    val areas: List<Pair<String, Int>>,
    /** 周一到周日各去过几天。 */
    val weekdays: List<Int>,
    /** 最早一条记录的日期。 */
    val since: LocalDate,
) {
    class Seat(val area: String, val seat: String, val times: Int, val last: LocalDate)

    companion object {
        private val MISSED = listOf("违约", "未签到", "超时", "爽约")
        private val NOT_USED = MISSED + listOf("取消", "过期", "失效", "已预约")

        /** [from] 之后（含当天）的记录；一条都没有返回 null。 */
        fun of(cards: List<LibraryCard>, from: LocalDate? = null): LibraryHabits? {
            val dated = cards.mapNotNull { card ->
                runCatching { LocalDate.parse(card.date.take(10)) }.getOrNull()?.let { it to card }
            }.filter { (date, _) -> from == null || date >= from }
            if (dated.isEmpty()) return null
            // 状态没认出来的不知道去没去，只算预约次数
            val used = dated.filter { (_, card) -> card.status.isNotBlank() && NOT_USED.none { it in card.status } }
            val days = used.map { it.first }.distinct()
            fun areaOf(card: LibraryCard) = card.area.ifBlank { card.place }
            return LibraryHabits(
                days = days.size,
                bookings = dated.size,
                missed = dated.count { (_, card) -> MISSED.any { it in card.status } },
                seats = used.filter { it.second.seat.isNotBlank() }.groupBy { (_, card) -> areaOf(card) to card.seat }
                    .map { (key, list) -> Seat(key.first, key.second, list.size, list.maxOf { it.first }) }
                    .sortedWith(compareByDescending<Seat> { it.times }.thenByDescending { it.last }),
                areas = used.map { areaOf(it.second) }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second },
                weekdays = (1..7).map { day -> days.count { it.dayOfWeek.isoDayNumber == day } },
                since = dated.minOf { it.first },
            )
        }
    }
}
