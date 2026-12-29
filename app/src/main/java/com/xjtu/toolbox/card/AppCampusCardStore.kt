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
        CampusCardCache.cardPrefs(context, accountId).edit()
            .putFloat("card_balance_cache", card.balance.toFloat())
            .putString("card_name_cache", card.name)
            .putLong("card_cache_time", System.currentTimeMillis())
            .apply()
    }

    /** 页面已先调用 persistCard；等流水时前台刷新可能已拿到更新的余额，不再重复写卡面。 */
    override suspend fun persist(
        card: CardInfo,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) {
        // 选的是不含今天的历史范围（上月、上学期）时，这段流水算不出「今日消费」和近 30 天日均，
        // 也不该盖掉磁盘上那份最新快照：只更新余额（#1027）
        if (!coversCurrentCardPeriod(to)) return
        val prefs = CampusCardCache.cardPrefs(context, accountId)
        prefs.edit()
            .putTodaySummary(todaySummaryOf(transactions))
            .putDailyRate(dailySpendRate(transactions))
            .apply()
        CampusCardCache.save(context, card, transactions, from, to, accountId)
    }
}
