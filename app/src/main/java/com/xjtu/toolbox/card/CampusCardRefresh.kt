package com.xjtu.toolbox.card

import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.widget.CampusCardWidgetUpdater
import com.xjtu.toolbox.dev.DemoOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val refreshLock = Mutex()

private const val CARD_REFRESH_MS = 60_000L

/** 常规前台事件在一分钟内合并。刚付款则只等满五秒，不丢掉这次刷新。 */
internal fun cardRefreshDelay(now: Long, last: Long, afterPayment: Boolean): Long? = when {
    last <= 0L || last > now || now - last >= CARD_REFRESH_MS -> 0L
    afterPayment -> (5_000L - (now - last)).coerceAtLeast(0L)
    else -> null
}

/** 每个窗口、账号独立节流。只有能发请求时才记一次，失败时也避免频繁重试。 */
internal class CardForegroundRefresh {
    private var lastAttempt = 0L
    var paymentPending = false
        private set

    fun paymentOpened() { paymentPending = true }

    suspend fun tryRefresh(now: Long, refresh: suspend (afterPayment: Boolean) -> Unit) {
        val afterPayment = paymentPending
        val wait = cardRefreshDelay(now, lastAttempt, afterPayment) ?: return
        delay(wait)
        val previous = lastAttempt
        lastAttempt = now + wait
        try {
            refresh(afterPayment)
        } catch (e: CancellationException) {
            // 窗口暂停或路由切换会中断尚未完成的请求，恢复前台时仍可重试。
            lastAttempt = previous
            throw e
        }
        paymentPending = false
    }
}

/** 余额与流水是两个独立接口。流水失败保留上次的统计，不把它当作零消费。 */
internal suspend fun fetchCardUpdate(
    card: suspend () -> CardInfo,
    transactions: suspend () -> List<Transaction>,
): Pair<CardInfo, List<Transaction>?> = coroutineScope {
    val tx = async {
        try {
            transactions()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    card() to tx.await()
}

/**
 * 抓一次校园卡余额与今日流水写进缓存，并刷新桌面小组件。
 *
 * 调用方：首页数据刷新（[com.xjtu.toolbox.home.HomeStatsRefresher]，和别的首页数据源共用
 * 同一套 TTL / 退避 / 串行节奏），以及前台、付款码收起后的刷新（AppRoot）。
 */
suspend fun refreshCampusCardCache(
    context: Context,
    site: SiteSession,
    isCurrent: () -> Boolean,
    afterPayment: Boolean = false,
): Boolean {
    val accountId = AccountContext.activeAccountId
    val generation = DemoOptions.generation
    val current = DemoOptions.captureNormalSession()
    fun valid() = current() && AccountContext.activeAccountId == accountId && isCurrent()
    if (!valid()) return false
    val appContext = context.applicationContext
    // 站点在请求途中也可能失效。自动刷新遇到二次验证必须静默退出。
    return withContext(Dispatchers.IO + SilentReAuth()) {
        refreshLock.withLock {
            if (!valid()) return@withLock false
            // 首页与前台生命周期可能同时触发。排队后重读，也涵盖刚从校园卡页返回的情况。
            val prefs = CampusCardCache.cardPrefs(appContext, accountId)
            val last = prefs.getLong("card_cache_time", 0L)
            val wait = cardRefreshDelay(System.currentTimeMillis(), last, afterPayment) ?: return@withLock true
            if (wait > 0L) {
                delay(wait)
                if (!valid()) return@withLock false
                if (prefs.getLong("card_cache_time", 0L) != last) return@withLock prefs.contains("card_balance_cache")
            }

            val api = CampusCardApi(site)
            val (info, recentTx) = fetchCardUpdate(
                card = { api.getCardInfo() },
                transactions = { api.getTransactions(page = 1, pageSize = 50).second },
            )
            var published = false
            DemoOptions.publishIfCurrent(generation) {
                if (!valid()) return@publishIfCurrent
                // 等待流水时，校园卡页可能已手动取回更新的余额。
                if (prefs.getLong("card_cache_time", 0L) != last) return@publishIfCurrent
                val editor = prefs.edit()
                    .putFloat("card_balance_cache", info.balance.toFloat())
                    .putString("card_name_cache", info.name)
                    .putLong("card_cache_time", System.currentTimeMillis())
                    .putMealLog(prefs, info.balance, recentTx)
                if (recentTx != null) {
                    editor.putTodaySummary(todaySummaryOf(recentTx)).putDailyRate(dailySpendRate(recentTx))
                }
                editor.apply()
                if (recentTx != null) runCatching {
                    com.xjtu.toolbox.notification.ReminderChecks(
                        com.xjtu.toolbox.notification.AndroidReminderHost(appContext),
                    ).checkCampusCardBalance(info.balance, info.pendingAmount, recentTx, accountId)
                }
                published = true
            }
            if (!published) return@withLock valid() && prefs.contains("card_balance_cache")
            CampusCardWidgetUpdater.requestUpdate(appContext)
            com.xjtu.toolbox.widget.SmartWidgetUpdater.requestUpdate(appContext)
            true
        }
    }
}
