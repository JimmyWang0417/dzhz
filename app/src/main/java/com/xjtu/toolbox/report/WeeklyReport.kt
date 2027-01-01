package com.xjtu.toolbox.report

import android.content.Context
import com.xjtu.toolbox.agent.WeeklyReportCardSpend
import com.xjtu.toolbox.agent.WeeklyReportFacts
import com.xjtu.toolbox.agent.WeeklyReportText
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.util.todayOnCampus

/**
 * 小岱周报的 Android 薄封装：数据计算与格式规则已下沉到 `:feature:agent` 的 [WeeklyReportFacts]。
 * 这里只负责读取 Android `SharedPreferences`、本机缓存以及绑定 [AppStrings]。
 */
internal object WeeklyReport {
    private const val PREFS = "weekly_report"

    /** [lines] 是数据行，[fallbackComment] 是模型不可用时的点评。 */
    class Facts(val lines: List<String>, val fallbackComment: String)

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", on).apply()
    }

    /** 没有可说的内容返回 null。 */
    fun facts(context: Context, account: String, nowMs: Long): Facts? {
        val dues = LmsDueStore.load(account)
        val transactions = CampusCardCache.load(context, account)?.transactions.orEmpty()
            .map { WeeklyReportCardSpend(it.amount, it.time) }
        val stats = WeeklyReportFacts.compute(
            dues = dues,
            transactions = transactions,
            today = todayOnCampus(),
            nowMs = nowMs,
        )
        val s = AppStrings.current
        val formatted = WeeklyReportFacts.format(
            stats = stats,
            text = object : WeeklyReportText {
                override fun homeworkSummary(total: Int, completed: Int, overdue: Int): String =
                    s.reportHomeworkSummary(total, completed) +
                        if (overdue > 0) s.reportHomeworkOverdue(overdue) else ""

                override fun nextWeekDdl(names: String, totalCount: Int): String =
                    s.reportNextWeekDdl(names) +
                        if (totalCount > WeeklyReportFacts.MAX_UPCOMING_NAMES) " " + s.reportNextWeekMore(totalCount) else ""

                override fun cardSpent(thisWeek: String, prevWeek: String?, diffPercent: Int?): String {
                    val compare = if (prevWeek != null && diffPercent != null) {
                        val direction = if (diffPercent >= 0) s.reportCardMore else s.reportCardLess
                        s.reportCardCompare(prevWeek, direction, WeeklyReportFacts.absPercent(diffPercent))
                    } else ""
                    return s.reportCardSpent(thisWeek, compare)
                }

                override val tipOverdue: String get() = s.reportTipOverdue
                override val tipUpcoming: String get() = s.reportTipUpcoming
                override val tipChill: String get() = s.reportTipChill
            },
        ) ?: return null
        return Facts(formatted.lines, formatted.fallbackComment)
    }
}
