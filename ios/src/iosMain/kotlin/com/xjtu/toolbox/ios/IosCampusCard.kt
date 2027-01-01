package com.xjtu.toolbox.ios

import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.campusCard
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CampusCardStore
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.MealLog
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.card.coversCurrentCardPeriod
import com.xjtu.toolbox.card.withTransactions
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** 校园卡的余额与流水快照，按账号分。存储名与其他端相同，删账号时公共层会一起清掉。 */
internal class IosCardCache(private val workspace: IosWorkspace) : CampusCardStore {
    private val owner = workspace.accountId
    private val store = iosAccountStore("campus_card_data_cache", owner)

    fun current(): CampusCardSnapshot? =
        store.getString(KEY)?.let { runCatching { AppJson.decodeFromString<CampusCardSnapshot>(it) }.getOrNull() }

    /** 上次写入的时刻，没写过是 0。拿它认出手里的结果是不是已经旧了。 */
    val savedAt: Long get() = store.getLong(KEY_AT, 0L)

    /** 记着的三餐，和流水跟没跟上余额。 */
    val mealLog: MealLog
        get() = store.getString(KEY_MEALS)?.let { runCatching { AppJson.decodeFromString<MealLog>(it) }.getOrNull() } ?: MealLog()

    override suspend fun load(accountId: String?): CampusCardSnapshot? = if (accountId == owner) current() else null

    override suspend fun persistCard(card: CardInfo, accountId: String?) {
        if (accountId == owner) save(card, null, null, null)
    }

    override suspend fun persist(
        card: CardInfo,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) {
        if (accountId == owner) save(card, transactions, from, to)
    }

    override suspend fun persistTransactions(
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) {
        if (accountId != owner || !coversCurrentCardPeriod(to)) return
        lock.withLock {
            workspace.publishIfCurrent {
                val previous = current() ?: return@publishIfCurrent
                // KEY_AT 和小组件的余额时间戳只在余额请求成功时更新。
                store.putString(KEY, AppJson.encodeToString(previous.withTransactions(transactions, from, to)))
                noteMeals(previous.cardInfo.balance, transactions, iosNowMs())
            }
        }
    }

    /** [transactions] 为 null、或查的是不含今天的旧区间时，只更新余额。[expected] 对不上说明有更新的一份，不写。 */
    suspend fun save(card: CardInfo, transactions: List<Transaction>?, from: LocalDate?, to: LocalDate?, expected: Long? = null) {
        val recent = transactions?.takeIf { from != null && to != null && coversCurrentCardPeriod(to) }
        var written = false
        lock.withLock {
            workspace.publishIfCurrent {
                if (expected != null && expected != savedAt) return@publishIfCurrent
                val now = iosNowMs()
                val previous = current()
                val next = if (recent != null) {
                    CampusCardSnapshot(card, recent, from.toString(), to.toString(), now, transactionsComplete = true)
                } else {
                    previous?.copy(cardInfo = card) ?: CampusCardSnapshot(cardInfo = card, savedAt = now)
                }
                store.putString(KEY, AppJson.encodeToString(next))
                store.putLong(KEY_AT, now)
                noteMeals(card.balance, recent, now)
                written = true
            }
        }
        if (written) IosSystem.onCardBalance(workspace, card.balance, recent)
    }

    private fun noteMeals(balance: Double, fresh: List<Transaction>?, now: Long) =
        store.putString(KEY_MEALS, AppJson.encodeToString(mealLog.noted(balance, fresh, now)))

    private companion object {
        const val KEY = "snapshot"
        const val KEY_AT = "saved_at"
        const val KEY_MEALS = "meal_log"

        /** 首页和详情页各有一个实例，共用一把锁。 */
        val lock = Mutex()
    }
}

/** 静默取一次余额写进 [cache]；[withTransactions] 或余额变了时，连近 30 天的流水。余额取不到就抛错。 */
internal suspend fun refreshIosCard(cache: IosCardCache, session: IosCampusSession, withTransactions: Boolean) {
    val before = cache.savedAt
    val source = session.campusCard(cache, interactive = false)
    val today = todayOnCampus()
    val from = today.minus(29, DateTimeUnit.DAY)
    val card = source.card()
    // 余额变过、流水还没跟上的，也接着取
    val spent = card.balance != cache.current()?.cardInfo?.balance || cache.mealLog.waitingSince > 0L
    val transactions = if (!withTransactions && !spent) null else try {
        source.allTransactions(from, today, maxPages = 10)
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null // 流水没拉全，余额照样更新
    }
    // 查的这段时间里校园卡页可能已经写了更新的一份
    cache.save(card, transactions, from, today, expected = before)
}
