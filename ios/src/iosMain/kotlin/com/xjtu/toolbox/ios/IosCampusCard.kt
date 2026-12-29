package com.xjtu.toolbox.ios

import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.campusCard
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CampusCardStore
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.card.coversCurrentCardPeriod
import com.xjtu.toolbox.card.withTransactions
import com.xjtu.toolbox.coupon.CouponPageSummary
import com.xjtu.toolbox.coupon.CouponSummary
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.MobileHomeSummary
import com.xjtu.toolbox.library.URGENT_BOOKING_ACTIONS
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/** 校园卡的余额与流水快照，按账号分。存储名与其他端相同，删账号时公共层会一起清掉。 */
internal class IosCardCache(private val workspace: IosWorkspace) : CampusCardStore {
    private val owner = workspace.accountId
    private val store = iosAccountStore("campus_card_data_cache", owner)

    fun current(): CampusCardSnapshot? =
        store.getString(KEY)?.let { runCatching { AppJson.decodeFromString<CampusCardSnapshot>(it) }.getOrNull() }

    /** 上次写入的时刻，没写过是 0。首页拿它判断要不要再查，也用来认出自己手里的结果是不是已经旧了。 */
    val savedAt: Long get() = store.getLong(KEY_AT, 0L)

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
                val next = if (recent != null) {
                    CampusCardSnapshot(card, recent, from.toString(), to.toString(), now, transactionsComplete = true)
                } else {
                    current()?.copy(cardInfo = card) ?: CampusCardSnapshot(cardInfo = card, savedAt = now)
                }
                store.putString(KEY, AppJson.encodeToString(next))
                store.putLong(KEY_AT, now)
                written = true
            }
        }
        if (written) IosSystem.onCardBalance(workspace, card.balance, recent)
    }

    private companion object {
        const val KEY = "snapshot"
        const val KEY_AT = "saved_at"

        /** 首页和详情页各有一个实例，共用一把锁。 */
        val lock = Mutex()
    }
}

/** 加餐券的两行摘要：券页写，校园卡页的入口读。 */
internal fun iosCouponSummary(workspace: IosWorkspace): CouponPageSummary {
    val store = iosAccountStore("campus_card", workspace.accountId)
    val key = "coupon_summary"
    return CouponPageSummary(
        read = { store.getString(key)?.let { runCatching { AppJson.decodeFromString<CouponSummary>(it) }.getOrNull() } },
        write = { summary -> workspace.publishIfCurrent { store.putString(key, AppJson.encodeToString(summary)) } },
    )
}

private const val MINUTE_MS = 60_000L
private const val CARD_INTERVAL_MS = 30 * MINUTE_MS
private const val LIBRARY_INTERVAL_MS = 10 * MINUTE_MS

/** 等着签到、返座时查得勤一些，签过到的要尽快消失。 */
private const val LIBRARY_URGENT_INTERVAL_MS = 2 * MINUTE_MS

/** 本机上次查到的余额和座位预约，不联网。键是 [AppRoute.id]。 */
internal fun iosSavedCampusStats(workspace: IosWorkspace): Map<String, HomeStat> = buildMap {
    if (workspace.session == null || !workspace.isCurrent()) return@buildMap
    IosCardCache(workspace).current()?.let { put(AppRoute.CampusCard.id, MobileHomeSummary.cardStat(it)) }
    IosLibraryStatus(workspace.accountId).homeStat()?.let { put(AppRoute.Library.id, it) }
}

/**
 * 首页的余额和座位预约。全程静默：密码被拒过、在冷却期就不碰学校，取不到返回上次的。
 * 离上次不久的不重查，[force] 为 true 时照查。返回的就是当下全部的几格，没有预约就没有图书馆那一格。
 */
internal suspend fun loadIosHomeCampusStats(
    workspace: IosWorkspace,
    force: Boolean = false,
): Map<String, HomeStat> = withContext(Dispatchers.Default) {
    val session = workspace.session ?: return@withContext emptyMap()
    // 一个一个来：前一个登录被拒之后 canRefreshSilently 会变 false，后一个就不会再交一次密码
    quietly {
        if (session.canRefreshSilently()) refreshIosCard(workspace, session, force)
    }
    quietly {
        val status = IosLibraryStatus(session.accountId)
        val urgent = status.fact?.actions.orEmpty().any { it in URGENT_BOOKING_ACTIONS }
        val interval = if (urgent) LIBRARY_URGENT_INTERVAL_MS else LIBRARY_INTERVAL_MS
        if ((force || isDue(status.checkedAt, interval)) && session.canRefreshSilently()) {
            refreshIosLibrary(workspace, session)
        }
    }
    iosSavedCampusStats(workspace)
}

private suspend fun refreshIosCard(workspace: IosWorkspace, session: IosCampusSession, force: Boolean) {
    val cache = IosCardCache(workspace)
    val before = cache.savedAt
    if (!force && !isDue(before, CARD_INTERVAL_MS)) return
    val source = session.campusCard(cache, interactive = false)
    val today = todayOnCampus()
    val from = today.minus(29, DateTimeUnit.DAY)
    val card = source.card()
    val transactions = try {
        source.allTransactions(from, today, maxPages = 10)
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null // 流水没拉全，余额照样更新
    }
    // 查的这段时间里校园卡页可能已经写了更新的一份
    cache.save(card, transactions, from, today, expected = before)
}

/** 手机往回调过时间的，也当成该查了。 */
private fun isDue(last: Long, interval: Long): Boolean = iosNowMs() - last !in 0 until interval

/** 失败不吭声；只有页面自己被取消时才往外抛。 */
private suspend fun quietly(block: suspend () -> Unit) {
    try {
        block()
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
    }
}
