package com.xjtu.toolbox.card

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteReply
import com.xjtu.toolbox.auth.channel
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.widget.BalanceCardStore
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

internal class KtorCampusCard private constructor(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val store: KtorCardMemory,
) : CampusCardSource by AppCampusCardSource(accounts.cardChannel(epoch, interactive = true), store) {
    constructor(
        accounts: KtorAccounts,
        epoch: Long,
        owner: String?,
        summarizeToday: (List<Transaction>, LocalDate) -> TodaySpendSummary?,
        onWidgetUpdated: () -> Unit = {},
    ) : this(accounts, epoch, KtorCardMemory(epoch, owner, summarizeToday, onWidgetUpdated))

    val snapshotFlow: StateFlow<CampusCardSnapshot?> get() = store.snapshots

    fun homeSnapshot(accountId: String): CampusCardSnapshot? = store.current(accountId)

    fun homeSource(): CampusCardSource = AppCampusCardSource(accounts.cardChannel(epoch, interactive = false), store.homeStore())
}

private fun KtorAccounts.cardChannel(epoch: Long, interactive: Boolean): SiteChannel = object : SiteChannel {
    private fun current() = state.value.active?.accountId?.let { sessionFor(epoch, it)?.channel(LoginType.CAMPUS_CARD, interactive) }
    override val siteName: String get() = LoginType.CAMPUS_CARD.label
    override val loginEpoch: Long get() = current()?.loginEpoch ?: -1L
    override fun token(name: String): String? = current()?.token(name)
    override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) {
        withAccount(epoch) { it.channel(LoginType.CAMPUS_CARD, interactive).ensureLogin(force, staleEpoch, userInitiated, silent) }
    }
    override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply =
        withAccount(epoch) { it.channel(LoginType.CAMPUS_CARD, interactive).send(request, call, method, followRedirects) }
    override suspend fun image(url: String, referer: String?): ByteArray? =
        withAccount(epoch) { it.channel(LoginType.CAMPUS_CARD, interactive).image(url, referer) }
}

private class KtorCardMemory(
    private val epoch: Long,
    private val owner: String?,
    private val summarizeToday: (List<Transaction>, LocalDate) -> TodaySpendSummary?,
    private val onWidgetUpdated: () -> Unit,
) : CampusCardStore {
    // Session IDs are transient. Never persist a user's transactions under a reusable file name.
    private val lock = Mutex()
    private val cached = MutableStateFlow<CampusCardSnapshot?>(null)
    // 详情页先存卡面，流水返回后再传同一张卡。期间首页可能已经刷新余额。
    // StateFlow 会合并相等值。即使余额相同，较新的写入也必须令旧请求失效。
    @kotlin.concurrent.Volatile
    private var writeRevision = 0L
    private var cardRevision = 0L
    private var detailWrite: Pair<CardInfo, Long>? = null
    val snapshots: StateFlow<CampusCardSnapshot?> = cached.asStateFlow()

    fun current(accountId: String?): CampusCardSnapshot? =
        cached.value?.takeIf { validOwner(accountId) }

    private fun validOwner(accountId: String?) = owner != null && owner == accountId &&
        owner == AccountContext.activeAccountId && epoch == AccountContext.switchEpoch

    override suspend fun load(accountId: String?) = lock.withLock { current(accountId) }

    private fun updateWidget(card: CardInfo, at: Long, transactions: List<Transaction>?) {
        val account = owner ?: return
        val date = campusDateTimeOf(at).date
        try {
            BalanceCardStore(account).update(
                card.balance.toFloat(), at, date,
                transactions?.let { summarizeToday(it, date) },
            ) { validOwner(account) }
        } catch (_: Exception) {
            // A launcher cache failure must not discard a successful card query.
            return
        }
        if (validOwner(account)) onWidgetUpdated()
    }

    private fun updateSpending(transactions: List<Transaction>, from: LocalDate, to: LocalDate) {
        val account = owner ?: return
        val today = campusDateTimeOf(Clock.System.now().toEpochMilliseconds()).date
        if (today !in from..to || !validOwner(account)) return
        try {
            val summary = summarizeToday(transactions, today) ?: return
            BalanceCardStore(account).updateSpending(today, summary) { validOwner(account) }
        } catch (_: Exception) {
            return
        }
        if (validOwner(account)) onWidgetUpdated()
    }

    // 首页请求发出后，详情页可能已写入更近的数据。
    fun homeStore(): CampusCardStore {
        val before = writeRevision
        val unchanged = { writeRevision == before }
        return object : CampusCardStore by this@KtorCardMemory {
            override suspend fun persistCard(card: CardInfo, accountId: String?) =
                this@KtorCardMemory.persistCard(card, accountId, unchanged)

            override suspend fun persistTransactions(
                transactions: List<Transaction>,
                from: LocalDate,
                to: LocalDate,
                accountId: String?,
            ) = this@KtorCardMemory.persistTransactions(transactions, from, to, accountId, unchanged)

            override suspend fun persist(
                card: CardInfo,
                transactions: List<Transaction>,
                from: LocalDate,
                to: LocalDate,
                accountId: String?,
            ) = this@KtorCardMemory.persist(card, transactions, from, to, accountId, unchanged)
        }
    }

    override suspend fun persistCard(card: CardInfo, accountId: String?) =
        persistCard(card, accountId, null)

    private suspend fun persistCard(card: CardInfo, accountId: String?, accept: (() -> Boolean)?) {
        lock.withLock {
            if (!validOwner(accountId) || accept?.invoke() == false) return@withLock
            val at = Clock.System.now().toEpochMilliseconds()
            writeRevision++
            cardRevision++
            if (accept == null) detailWrite = card to cardRevision
            cached.value = current(accountId)?.copy(cardInfo = card)
                ?: CampusCardSnapshot(cardInfo = card, savedAt = at)
            updateWidget(card, at, null)
        }
    }

    override suspend fun persist(
        card: CardInfo,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) = persist(card, transactions, from, to, accountId, null)

    override suspend fun persistTransactions(
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) = persistTransactions(transactions, from, to, accountId) { true }

    private suspend fun persistTransactions(
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
        accept: () -> Boolean,
    ) {
        if (!coversCurrentCardPeriod(to)) return
        lock.withLock {
            val previous = current(accountId) ?: return@withLock
            if (!accept()) return@withLock
            // An unavailable balance must not acquire a new timestamp from a successful ledger request.
            writeRevision++
            cached.value = previous.withTransactions(transactions.toList(), from, to)
            updateSpending(transactions, from, to)
        }
    }

    private suspend fun persist(
        card: CardInfo,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
        accept: (() -> Boolean)?,
    ) {
        lock.withLock {
            if (!validOwner(accountId) || accept?.invoke() == false) return@withLock
            val at = Clock.System.now().toEpochMilliseconds()
            val today = campusDateTimeOf(at).date
            val detail = detailWrite
            if (accept == null && detail != null && detail.first === card && detail.second != cardRevision) {
                val newer = current(accountId) ?: return@withLock
                if (today in from..to && newer.cardInfo.account == card.account && newer.cardInfo.studentNo == card.studentNo) {
                    writeRevision++
                    cached.value = newer.withTransactions(transactions.toList(), from, to)
                    updateSpending(transactions, from, to)
                }
                return@withLock
            }
            writeRevision++
            cardRevision++
            if (!coversCurrentCardPeriod(to, today)) {
                cached.value = current(accountId)?.copy(cardInfo = card)
                    ?: CampusCardSnapshot(cardInfo = card, savedAt = at)
                updateWidget(card, at, null)
                return@withLock
            }
            cached.value = CampusCardSnapshot(
                card, transactions.toList(), from.toString(), to.toString(),
                at, transactionsComplete = true,
            )
            updateWidget(card, at, transactions.takeIf { today in from..to })
        }
    }
}
