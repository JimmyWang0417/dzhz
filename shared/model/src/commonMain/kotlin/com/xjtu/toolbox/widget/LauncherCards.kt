package com.xjtu.toolbox.widget

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.card.TodaySpendSummary
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.formatFixed
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

object TodoCard {
    fun dueLabel(expiresAt: Long, now: Long, zone: TimeZone = CampusTimeZone): String {
        if (expiresAt <= 0) return ""
        val at = Instant.fromEpochMilliseconds(expiresAt).toLocalDateTime(zone)
        val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
        val clock = minuteOfDayText(at.hour * 60 + at.minute)
        return when (at.date.toEpochDays() - today.toEpochDays()) {
            0L -> "今天 $clock"
            1L -> "明天 $clock"
            else -> "${at.monthNumber}/${at.day}"
        }
    }

    fun itemTitle(item: InboxItem): String =
        if (item.title == item.source && item.body.isNotBlank()) item.body else item.title

    fun nextChange(inbox: InboxData?, now: Long): Long? =
        inbox?.todos?.values?.flatten().orEmpty()
            .flatMap { listOf(it.expiresAt, it.availableAt) }
            .filter { it > now }
            .minOrNull()

    fun accent(item: InboxItem, courseColor: (String) -> Int): Int =
        item.colorCourse?.let(courseColor) ?: item.colorArgb ?: InboxCategories.argb(item.category)

    fun countText(size: Int) = if (size == 0) "" else "$size 项"
}

/** 按账号隔离的私密摘要，绝不在此存储卡号、姓名或交易明细。 */
@Serializable
data class BalanceCard(
    val balance: Float = -1f,
    val todaySpend: Float = -1f,
    val breakfast: Float = -1f,
    val lunch: Float = -1f,
    val dinner: Float = -1f,
    val cacheTime: Long = 0L,
    val day: String = "",
) {
    val updated get() = if (cacheTime == 0L) "--:--" else campusClockText(cacheTime)

    fun onDate(date: LocalDate): BalanceCard =
        if (day == date.toString()) this else BalanceCard(balance, cacheTime = cacheTime)

    fun refresh(amount: Float, at: Long, today: LocalDate, summary: TodaySpendSummary?): BalanceCard {
        if (summary == null) return onDate(today).copy(balance = amount, cacheTime = at)
        return BalanceCard(amount, summary.total.toFloat(), summary.breakfast.toFloat(),
            summary.lunch.toFloat(), summary.dinner.toFloat(), at, today.toString())
    }

    companion object {
        /** 打开「隐藏余额和成绩」后，小组件里的金额都写成这个，没查到的也一样。 */
        const val HIDDEN = "••••"

        fun money(value: Float, format: (Float, Int) -> String = ::formatFixed, hidden: Boolean = false) = when {
            hidden -> HIDDEN
            value < 0f -> "--"
            else -> "¥" + format(value, 2)
        }

        fun meal(value: Float, format: (Float, Int) -> String = ::formatFixed, hidden: Boolean = false) = when {
            hidden -> HIDDEN
            value < 0f -> "--"
            value >= 100f -> format(value, 0)
            value >= 10f -> format(value, 1)
            else -> format(value, 2)
        }
    }
}

class BalanceCardStore(account: String) {
    private val prefs = keyValueStore("widget_balance" + AccountContext.scheduleSuffix(account.also { require(it.isNotBlank()) }))

    private fun read() = prefs.getString("summary")?.let {
        runCatching { Json.decodeFromString<BalanceCard>(it) }.getOrNull()
    } ?: BalanceCard()

    fun current(today: LocalDate = todayOnCampus()) = prefs.withFreshSnapshot { read().onDate(today) }

    fun update(amount: Float, at: Long, today: LocalDate, summary: TodaySpendSummary?, isCurrent: () -> Boolean) {
        prefs.withFreshSnapshot {
            if (isCurrent()) prefs.putString("summary", Json.encodeToString(read().refresh(amount, at, today, summary)))
        }
    }

    /** 流水更新不代表余额也刷新了，保留上次成功查询的金额和时间。 */
    fun updateSpending(today: LocalDate, summary: TodaySpendSummary, isCurrent: () -> Boolean) {
        prefs.withFreshSnapshot {
            val existing = read()
            val next = existing.refresh(existing.balance, existing.cacheTime, today, summary)
            if (isCurrent()) prefs.putString("summary", Json.encodeToString(next))
        }
    }

    fun clear() = prefs.withFreshSnapshot { prefs.remove("summary") }
}
