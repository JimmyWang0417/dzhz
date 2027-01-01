package com.xjtu.toolbox.card

import android.content.Context
import kotlinx.datetime.LocalDate

/** `:app` 侧的校园卡落盘装配 —— `:shared:model` 的 [CampusCardStore] 在 Android 上的实现。 */
fun appCampusCardStore(context: Context): CampusCardStore = CampusCardCacheStore(context.applicationContext)

private class CampusCardCacheStore(private val context: Context) : CampusCardStore {

    override suspend fun load(accountId: String?): CampusCardSnapshot? =
        CampusCardCache.load(context, accountId)

    /** 写首页/小组件读的那组 key。 */
    override suspend fun persistCard(card: CardInfo, accountId: String?) {
        val prefs = CampusCardCache.cardPrefs(context, accountId)
        prefs.edit()
            .putFloat("card_balance_cache", card.balance.toFloat())
            .putString("card_name_cache", card.name)
            .putLong("card_cache_time", System.currentTimeMillis())
            .putMealLog(prefs, card.balance, null)
            .apply()
    }

    /** 页面已先调用 persistCard；等流水时前台刷新可能已拿到更新的余额，不再重复写卡面。 */
    override suspend fun persist(
        card: CardInfo,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) = saveTransactions(card, transactions, from, to, accountId)

    override suspend fun persistTransactions(
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) = saveTransactions(null, transactions, from, to, accountId)

    private fun saveTransactions(
        card: CardInfo?,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) {
        // 历史区间不能覆盖近期流水，也不能用来计算今日消费或近 30 天日均（#1027）。
        if (!coversCurrentCardPeriod(to)) return
        val prefs = CampusCardCache.cardPrefs(context, accountId)
        prefs.edit()
            .putTodaySummary(todaySummaryOf(transactions))
            .putDailyRate(dailySpendRate(transactions))
            .putMealLog(prefs, card?.balance ?: prefs.getFloat("card_balance_cache", 0f).toDouble(), transactions)
            .apply()
        CampusCardCache.save(context, card, transactions, from, to, accountId)
    }
}
