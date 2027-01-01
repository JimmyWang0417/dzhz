package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.lmsInstant
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.formatFixed
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Per-account toggle for the Sunday weekly report ("小岱周报").
 * Uses the shared [KeyValueStore] seam so non-Android hosts keep independent account state.
 */
object WeeklyReportPreferences {
    const val PREFS_NAME = "weekly_report"
    private const val KEY_ENABLED = "enabled"

    private fun storeFor(accountId: String?): KeyValueStore {
        val suffix = accountId?.takeIf { it.isNotBlank() }?.let(AccountContext::scheduleSuffix).orEmpty()
        return keyValueStore(PREFS_NAME + suffix)
    }

    fun isEnabled(accountId: String? = AccountContext.activeAccountId): Boolean =
        storeFor(accountId).getBoolean(KEY_ENABLED, false)

    fun setEnabled(enabled: Boolean, accountId: String? = AccountContext.activeAccountId) {
        storeFor(accountId).putBoolean(KEY_ENABLED, enabled)
    }

    fun clearAccount(accountId: String) {
        if (accountId.isBlank()) return
        storeFor(accountId).erasePartition()
    }
}

/** Single campus card transaction projected down to the amount and YYYY-MM-DD date. */
data class WeeklyReportCardSpend(val amount: Double, val date: String)

/** Platform-neutral weekly report snapshot computed solely from local caches. */
data class WeeklyReportStats(
    val weekHomeworkCount: Int = 0,
    val weekOverdueCount: Int = 0,
    val upcomingDeadlines: List<String> = emptyList(),
    val totalUpcomingCount: Int = 0,
    val thisWeekSpend: Double = 0.0,
    val prevWeekSpend: Double = 0.0,
) {
    val completedCount: Int get() = (weekHomeworkCount - weekOverdueCount).coerceAtLeast(0)

    val hasContent: Boolean
        get() = weekHomeworkCount > 0 || totalUpcomingCount > 0 || thisWeekSpend > 0.0

    /** Rounded percentage change vs previous week; null when either week has no spend. */
    val spendDiffPercent: Int?
        get() = if (thisWeekSpend > 0.0 && prevWeekSpend > 0.0) {
            ((thisWeekSpend - prevWeekSpend) / prevWeekSpend * 100.0).roundToInt()
        } else null
}

/** Localized weekly report lines and fallback comment when the LLM is unavailable. */
data class WeeklyReportContent(
    val lines: List<String>,
    val fallbackComment: String,
)

/** Caller-provided localized templates for formatting [WeeklyReportStats]. */
interface WeeklyReportText {
    fun homeworkSummary(total: Int, completed: Int, overdue: Int): String
    fun nextWeekDdl(names: String, totalCount: Int): String
    fun cardSpent(thisWeek: String, prevWeek: String?, diffPercent: Int?): String
    val tipOverdue: String
    val tipUpcoming: String
    val tipChill: String
}

/**
 * Pure computation and formatting rules for the Sunday weekly report.
 * Only reads already-cached LMS deadlines and campus card transactions; never hits the network.
 */
object WeeklyReportFacts {
    const val DAY_MS = 86_400_000L
    const val MAX_UPCOMING_NAMES = 3

    fun compute(
        dues: List<LmsDue>,
        transactions: List<WeeklyReportCardSpend>,
        today: LocalDate,
        nowMs: Long,
    ): WeeklyReportStats {
        fun deadlineMs(d: LmsDue): Long? = lmsInstant(d.deadline)?.toEpochMilliseconds()

        val thisWeek = dues.filter { d ->
            deadlineMs(d)?.let { it in (nowMs - 7 * DAY_MS)..<nowMs } == true
        }
        val overdue = thisWeek.count { !it.submitted }

        val ahead = dues
            .filter { d -> !d.submitted && deadlineMs(d)?.let { it in nowMs..(nowMs + 7 * DAY_MS) } == true }
            .sortedBy { deadlineMs(it) }
        val aheadNames = ahead.take(MAX_UPCOMING_NAMES).map { it.title.ifBlank { it.courseName } }

        fun spent(fromDaysAgo: Int, toDaysAgo: Int): Double {
            val from = today.minus(fromDaysAgo, DateTimeUnit.DAY).toString()
            val to = today.minus(toDaysAgo, DateTimeUnit.DAY).toString()
            return transactions
                .filter { it.amount < 0.0 && it.date.take(10) in from..to }
                .sumOf { -it.amount }
        }

        val thisSpent = spent(6, 0)
        val prevSpent = spent(13, 7)

        return WeeklyReportStats(
            weekHomeworkCount = thisWeek.size,
            weekOverdueCount = overdue,
            upcomingDeadlines = aheadNames,
            totalUpcomingCount = ahead.size,
            thisWeekSpend = thisSpent,
            prevWeekSpend = prevSpent,
        )
    }

    /** Formats [stats] using [text]. Returns null when there is nothing worth reporting. */
    fun format(stats: WeeklyReportStats, text: WeeklyReportText): WeeklyReportContent? {
        if (!stats.hasContent) return null
        val lines = mutableListOf<String>()
        if (stats.weekHomeworkCount > 0) {
            lines += text.homeworkSummary(stats.weekHomeworkCount, stats.completedCount, stats.weekOverdueCount)
        }
        if (stats.totalUpcomingCount > 0) {
            val names = stats.upcomingDeadlines.joinToString("\u3001")
            lines += text.nextWeekDdl(names, stats.totalUpcomingCount)
        }
        if (stats.thisWeekSpend > 0.0) {
            val prevFormatted = if (stats.prevWeekSpend > 0.0) moneyText(stats.prevWeekSpend) else null
            lines += text.cardSpent(moneyText(stats.thisWeekSpend), prevFormatted, stats.spendDiffPercent)
        }
        if (lines.isEmpty()) return null
        val fallback = when {
            stats.weekOverdueCount > 0 -> text.tipOverdue
            stats.totalUpcomingCount > 0 -> text.tipUpcoming
            else -> text.tipChill
        }
        return WeeklyReportContent(lines, fallback)
    }

    /** Two decimal places with trailing zeros stripped: `12.0` -> `"12"`, `12.50` -> `"12.5"`. */
    fun moneyText(value: Double): String = formatFixed(value, 2).trimEnd('0').trimEnd('.')

    /** Convenience helper returning the absolute percentage magnitude. */
    fun absPercent(diffPercent: Int): Int = abs(diffPercent)
}
