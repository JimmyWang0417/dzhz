package com.xjtu.toolbox.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.EventNote
import androidx.compose.material.icons.filled.CreditCard
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.dailySpendRate
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.formatFixed
import kotlinx.datetime.LocalDate

/** 旧缓存以 -1f 表示缺值。真实余额也可能是 -1 元，取数时另传是否有值。 */
data class MobileHomeCardCache(
    val balance: Float,
    val dailyRate: Float,
    val hasBalance: Boolean = balance != -1f,
) {
    companion object {
        /** 没有独立余额/日均缓存时，从当前账号的快照计算。 */
        fun fromSnapshot(snapshot: CampusCardSnapshot?, today: LocalDate): MobileHomeCardCache =
            MobileHomeCardCache(
                hasBalance = snapshot != null,
                balance = snapshot?.cardInfo?.balance?.toFloat() ?: -1f,
                dailyRate = snapshot?.let { dailySpendRate(it.transactions, today)?.toFloat() } ?: -1f,
            )
    }
}

/** 手机首页共用同一份已登录速览与校园卡摘要，只读取当前账号已有的快照。 */
object MobileHomeSummary {
    fun glances(
        loggedIn: Boolean,
        cachedBalance: Float,
        cachedDailyRate: Float,
        stats: Map<String, HomeStat>,
        hasBalance: Boolean = cachedBalance != -1f,
        formatBalance: (Float) -> String = { formatFixed(it, 2) },
    ): List<HomeGlanceItem> {
        if (!loggedIn) return emptyList()
        val strings = HomeStrings.current
        val runway = com.xjtu.toolbox.card.runwayDays(
            cachedBalance.toDouble(),
            cachedDailyRate.takeIf { it > 0f }?.toDouble(),
        )
        // 有日均时按「还够几天」判断，没有才退回按金额
        val lowBalance = hasBalance && (if (runway != null) runway <= 3 else cachedBalance <= 30f)
        val exam = stats[EXAM_KEY]
        return buildList {
            add(
                HomeGlanceItem(
                    icon = Icons.Default.CreditCard,
                    label = if (lowBalance) strings.summaryLowBalance else strings.summaryCardBalance,
                    value = if (hasBalance) "¥${formatBalance(cachedBalance)}" else "—",
                    caption = runway?.let { if (it <= 2) strings.summaryRunwayCritical else strings.summaryRunwayDays(it) },
                    number = cachedBalance.takeIf { hasBalance }?.toDouble(),
                    tone = if (lowBalance) HomeTone.ALERT else HomeTone.NORMAL,
                    route = AppRoute.CampusCard,
                )
            )
            if (exam != null) {
                add(
                    HomeGlanceItem(
                        icon = Icons.AutoMirrored.Filled.EventNote,
                        label = exam.detail?.substringBefore(" · ")?.ifBlank { null } ?: strings.summaryNextExam,
                        value = exam.value,
                        // 考试速览格多一行：时间、考场、座号
                        caption = exam.detail?.substringAfter(" · ", "")?.ifBlank { null },
                        tone = HomeTone.ACCENT,
                        route = AppRoute.Schedule,
                    )
                )
            }
        }
    }

    fun cardStat(balance: Double, transactions: List<Transaction>): HomeStat {
        val strings = HomeStrings.current
        val last = transactions.firstOrNull()
        fun signed(amount: Double) = (if (amount >= 0) "+" else "") + formatFixed(amount, 2)
        return HomeStat(
            "¥" + formatFixed(balance, 2),
            when {
                balance < 20.0 -> strings.summaryBalanceRechargeHint
                last != null -> strings.summaryRecentMerchant(last.displayMerchant.take(8), signed(last.amount))
                else -> strings.summaryCardBalance
            },
            lines = transactions.take(4).map { t -> HomeLine(t.displayMerchant.take(10) + "  " + signed(t.amount)) },
        )
    }
}
