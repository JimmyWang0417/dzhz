package com.xjtu.toolbox.card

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    ) : this(accounts, epoch, KtorCardMemory(accounts, epoch, owner, summarizeToday, onWidgetUpdated))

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
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val owner: String?,
    private val summarizeToday: (List<Transaction>, LocalDate) -> TodaySpendSummary?,
    private val onWidgetUpdated: () -> Unit,
) : CampusCardStore {
    // Session IDs are transient. Never persist a user's transactions under a reusable file name.
    private val cached = MutableStateFlow<CampusCardSnapshot?>(null)
    // Each detail request passes the exact same card back when its transactions arrive.
    // Keep requests distinct even when StateFlow conflates identical balances.
    private val pending = mutableListOf<Pair<CardInfo, Long>>()
    private var droppedPending = false
    private var writeRevision = 0L
    private var ledgerRevision = 0L
    val snapshots: StateFlow<CampusCardSnapshot?> = cached.asStateFlow()

    fun current(accountId: String?): CampusCardSnapshot? = accounts.withIdentityLock {
        cached.value?.takeIf { validOwner(accountId) }
    }

    private fun validOwner(accountId: String?) = owner != null && owner == accountId &&
        accounts.ownsSession(epoch, owner)

    override suspend fun load(accountId: String?) = current(accountId)

    private class HomeWrite(var expected: Long)

    private suspend fun publish(accountId: String?, home: HomeWrite?, write: () -> Unit) {
        val caller = currentCoroutineContext()
        accounts.withIdentityLock {
            caller.ensureActive()
            if (!validOwner(accountId) || home != null && home.expected != writeRevision) return@withIdentityLock
            write()
            // The second half of this home refresh may follow its own balance write.
            home?.expected = writeRevision
        }
    }

    private fun updateWidget(card: CardInfo, at: Long, transactions: List<Transaction>?) {
        val account = owner ?: return
        val date = campusDateTimeOf(at).date
        try {
            BalanceCardStore(account).update(
                card.balance.toFloat(), at, date,
                transactions?.let { summarizeToday(it, date) },
            ) { validOwner(account) }
        } catch (cancel: CancellationException) {
            throw cancel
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
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return
        }
        if (validOwner(account)) onWidgetUpdated()
    }

    // 首页请求发出后，详情页可能已写入更近的数据。
    fun homeStore(): CampusCardStore {
        val home = accounts.withIdentityLock { HomeWrite(writeRevision) }
        return object : CampusCardStore by this@KtorCardMemory {
            override suspend fun persistCard(card: CardInfo, accountId: String?) =
                this@KtorCardMemory.persistCard(card, accountId, home)

            override suspend fun persistTransactions(
                transactions: List<Transaction>,
                from: LocalDate,
                to: LocalDate,
                accountId: String?,
            ) = this@KtorCardMemory.persistTransactions(transactions, from, to, accountId, home)

            override suspend fun persist(
                card: CardInfo,
                transactions: List<Transaction>,
                from: LocalDate,
                to: LocalDate,
                accountId: String?,
            ) = this@KtorCardMemory.persist(card, transactions, from, to, accountId, home)
        }
    }

    override suspend fun persistCard(card: CardInfo, accountId: String?) =
        persistCard(card, accountId, null)

    private suspend fun persistCard(card: CardInfo, accountId: String?, home: HomeWrite?) {
        publish(accountId, home) {
            val at = Clock.System.now().toEpochMilliseconds()
            writeRevision++
            if (home == null) {
                // Failed ledger requests never send a completion. Bound retained cards and
                // stop trusting unidentified standalone completions after eviction.
                if (pending.size == 16) {
                    pending.removeAt(0)
                    droppedPending = true
                }
                pending += card to writeRevision
            }
            cached.value = cached.value?.copy(cardInfo = card, savedAt = at)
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
    ) = persistTransactions(transactions, from, to, accountId, null)

    private suspend fun persistTransactions(
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
        home: HomeWrite?,
    ) {
        if (!coversCurrentCardPeriod(to)) return
        publish(accountId, home) {
            val previous = cached.value ?: return@publish
            // An unavailable balance must not acquire a new timestamp from a successful ledger request.
            ledgerRevision = ++writeRevision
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
        home: HomeWrite?,
    ) {
        publish(accountId, home) {
            val at = Clock.System.now().toEpochMilliseconds()
            val today = campusDateTimeOf(at).date
            val index = if (home == null) pending.indexOfFirst { it.first === card } else -1
            if (index >= 0) {
                val started = pending.removeAt(index).second
                val newer = cached.value ?: return@publish
                if (started > ledgerRevision && today in from..to &&
                    newer.cardInfo.account == card.account && newer.cardInfo.studentNo == card.studentNo
                ) {
                    ledgerRevision = started
                    writeRevision++
                    cached.value = newer.withTransactions(transactions.toList(), from, to)
                    updateSpending(transactions, from, to)
                }
                return@publish
            }
            if (home == null && droppedPending) return@publish
            writeRevision++
            if (!coversCurrentCardPeriod(to, today)) {
                cached.value = cached.value?.copy(cardInfo = card, savedAt = at)
                    ?: CampusCardSnapshot(cardInfo = card, savedAt = at)
                updateWidget(card, at, null)
                return@publish
            }
            ledgerRevision = writeRevision
            cached.value = CampusCardSnapshot(
                card, transactions.toList(), from.toString(), to.toString(),
                at, transactionsComplete = true,
            )
            updateWidget(card, at, transactions.takeIf { today in from..to })
        }
    }
}
