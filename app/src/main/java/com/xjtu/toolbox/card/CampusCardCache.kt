package com.xjtu.toolbox.card

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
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

private const val MEAL_LOG_KEY = "card_meal_log"

private fun SharedPreferences.mealLog(): MealLog =
    getString(MEAL_LOG_KEY, null)?.let { runCatching { AppJson.decodeFromString<MealLog>(it) }.getOrNull() } ?: MealLog()

/** 查过一次余额就记一次，首页据此说关心的话。[transactions] 是一起取到的流水，没取到是 null。 */
internal fun SharedPreferences.Editor.putMealLog(prefs: SharedPreferences, balance: Double, transactions: List<Transaction>?): SharedPreferences.Editor =
    putString(MEAL_LOG_KEY, AppJson.encodeToString(prefs.mealLog().noted(balance, transactions, System.currentTimeMillis())))

/** [saved] 是校园卡页存下的流水，补上后台没取到的早些日子。 */
internal fun savedMealFacts(prefs: SharedPreferences, saved: List<Transaction>, today: LocalDate): MealFacts? = prefs.mealLog().facts(saved, today)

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


internal data class CardAmounts(val balance: Float? = null, val dailyRate: Float = -1f, /** 流水最近一次确认是新的时刻。 */ val mealsAt: Long = 0L)

private fun SharedPreferences.amounts() = CardAmounts(
    getFloat("card_balance_cache", Float.NaN).takeIf { it.isFinite() },
    getFloat("card_daily_rate_cache", -1f),
    mealLog().checkedAt,
)

/** 首页和仍在栈内的校园卡页都直接观察当前账号的余额，不必等整段流水取完。 */
@Composable
internal fun rememberCardAmounts(accountId: String): CardAmounts {
    if (accountId.isBlank()) return CardAmounts()
    val context = LocalContext.current
    val prefs = remember(context, accountId) { CampusCardCache.cardPrefs(context, accountId) }
    var amounts by remember(prefs) { mutableStateOf(prefs.amounts()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "card_balance_cache" || key == "card_daily_rate_cache" || key == MEAL_LOG_KEY) {
                amounts = prefs.amounts()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        amounts = prefs.amounts()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return amounts
}

/** 余额独立更新，旧流水快照只提供明细。旧版没有独立缓存时仍能读快照。 */
internal fun cardBalance(cached: Float?, snapshot: CampusCardSnapshot?): Double? =
    cached?.takeIf { it.isFinite() }?.toDouble() ?: snapshot?.cardInfo?.balance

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

    /** 只更新流水时，在同一把锁内取最新卡面并写回，避免覆盖其他窗口刚保存的快照。 */
    @Synchronized
    fun save(
        context: Context,
        cardInfo: CardInfo?,
        transactions: List<Transaction>,
        // kotlinx-datetime 的日期（端口与屏都用它）；这里只 `toString()` 存成 `yyyy-MM-dd`，
        // 与 java.time 的 `LocalDate.toString()` 同一格式 ⇒ 老数据照样能读。
        rangeStart: LocalDate,
        rangeEnd: LocalDate,
        accountId: String? = AccountContext.activeAccountId,
    ) {
        val base = if (cardInfo != null) {
            CampusCardSnapshot(cardInfo, savedAt = System.currentTimeMillis())
        } else {
            // 无卡面时仅保留已独立写入的消费统计，不能凭空创建零余额。
            load(context, accountId) ?: return
        }
        val snapshot = base.withTransactions(transactions, rangeStart, rangeEnd)
        context.getSharedPreferences(prefsName(accountId), Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, AppJson.encodeToString(snapshot))
            .apply()
    }

    /** 删除指定账号（默认当前账号）的校园卡缓存。删除账号时传被删的那个。 */
    @Synchronized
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
