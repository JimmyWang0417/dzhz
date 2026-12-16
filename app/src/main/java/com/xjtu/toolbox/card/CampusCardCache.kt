package com.xjtu.toolbox.card

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.util.AppJson
import kotlinx.datetime.LocalDate

// ==================== 校园卡在 Android 上的落盘 ====================
// 首页卡片、桌面小组件、AgentTool、DiningHabit 读同一份，文件与键名不能改。

/** 写进 [CampusCardCache.cardPrefs]，首页读；算不出来时保留上一次的值。 */
fun android.content.SharedPreferences.Editor.putDailyRate(rate: Double?): android.content.SharedPreferences.Editor =
    if (rate == null) this else putFloat("card_daily_rate_cache", rate.toFloat())

/** 写入 [CampusCardCache.cardPrefs] 里首页卡片与校园卡小组件读取的那组 key。 */
fun android.content.SharedPreferences.Editor.putTodaySummary(s: TodaySpendSummary): android.content.SharedPreferences.Editor =
    putString(TODAY_DATE_KEY, java.time.LocalDate.now(com.xjtu.toolbox.util.CampusZoneId).toString())
        .putFloat("card_today_spend_cache", s.total.toFloat())
        .putFloat("card_today_breakfast_cache", s.breakfast.toFloat())
        .putFloat("card_today_lunch_cache", s.lunch.toFloat())
        .putFloat("card_today_dinner_cache", s.dinner.toFloat())
        .remove("card_recent_tx_cache")

/** 「今日」那组值算的是哪一天（北京时间 yyyy-MM-dd）。 */
private const val TODAY_DATE_KEY = "card_today_date"

/**
 * 读「今日」那组值（今日消费、早中晚三餐）；算它的那天不是今天就返回 -1（显示成「--」）。
 * 小组件、智能卡片、小岱欢迎语都直接读缓存，过了零点没联网前不能把昨天的花费说成「今日」（#1027）。
 * 老版本没写日期：退回看缓存时刻是哪天。
 */
fun android.content.SharedPreferences.todayCardFloat(key: String): Float {
    val zone = com.xjtu.toolbox.util.CampusZoneId
    val day = getString(TODAY_DATE_KEY, null)
        ?: getLong("card_cache_time", 0L).takeIf { it > 0L }
            ?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }
    return if (day == java.time.LocalDate.now(zone).toString()) getFloat(key, -1f) else -1f
}


object CampusCardCache {
    private const val PREFS_PREFIX = "campus_card_data_cache"
    private const val KEY = "snapshot"

    private fun prefsName(accountId: String? = AccountContext.activeAccountId): String =
        PREFS_PREFIX + AccountContext.suffixFor(accountId)

    fun load(context: Context, accountId: String? = AccountContext.activeAccountId): CampusCardSnapshot? {
        val raw = context.getSharedPreferences(prefsName(accountId), Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return null
        return runCatching { AppJson.decodeFromString<CampusCardSnapshot>(raw) }.getOrNull()
    }

    fun save(
        context: Context,
        cardInfo: CardInfo,
        transactions: List<Transaction>,
        // kotlinx-datetime 的日期（端口与屏都用它）；这里只 `toString()` 存成 `yyyy-MM-dd`，
        // 与 java.time 的 `LocalDate.toString()` 同一格式 ⇒ 老数据照样能读。
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        accountId: String? = AccountContext.activeAccountId,
    ) {
        val snapshot = CampusCardSnapshot(
            cardInfo = cardInfo,
            transactions = transactions,
            rangeStart = rangeStart.toString(),
            rangeEnd = rangeEnd.toString(),
            savedAt = System.currentTimeMillis(),
            transactionsComplete = true,
        )
        context.getSharedPreferences(prefsName(accountId), Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, AppJson.encodeToString(snapshot))
            .apply()
    }

    /** 删除指定账号（默认当前账号）的校园卡缓存。删除账号时传被删的那个。 */
    fun clear(context: Context, accountId: String? = AccountContext.activeAccountId) {
        context.getSharedPreferences(prefsName(accountId), Context.MODE_PRIVATE).edit().clear().apply()
    }

    /**
     * 指定账号（默认当前账号）命名空间下的校园卡余额/流水缓存 SharedPreferences。
     * 联网刷新要在发起请求时定下账号传进来，理由见 [AccountContext.suffixFor]。
     */
    fun cardPrefs(
        context: Context,
        accountId: String? = AccountContext.activeAccountId,
    ): android.content.SharedPreferences =
        context.getSharedPreferences("campus_card" + AccountContext.suffixFor(accountId), Context.MODE_PRIVATE)
}
