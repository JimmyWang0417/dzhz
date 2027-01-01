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

    fun needsHomeLedger(accountId: String, from: LocalDate, to: LocalDate, nowMs: Long) =
        store.needsHomeLedger(accountId, from, to, nowMs)

    fun homeSource(): CampusCardSource = AppCampusCardSource(accounts.cardChannel(epoch, interactive = false), store.requestStore())

    override fun forRefresh(): CampusCardSource =
        AppCampusCardSource(accounts.cardChannel(epoch, interactive = true), store.requestStore(detail = true))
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
    // Unscoped callers pass the exact same card back when their transactions arrive.
    private val pending = mutableListOf<Pair<CardInfo, Long>>()
    private var droppedPending = false
    // Starting a detail read orders its two results without invalidating any other read.
    private var sequence = 0L
    private var balanceRevision = 0L
    private var ledgerRevision = 0L
    private val writeRevision get() = maxOf(balanceRevision, ledgerRevision)
    // savedAt belongs to the balance. A resume/payment balance read must not extend ledger freshness.
    private var ledgerAt: Long? = null
    val snapshots: StateFlow<CampusCardSnapshot?> = cached.asStateFlow()

    fun current(accountId: String?): CampusCardSnapshot? = accounts.withIdentityLock {
        cached.value?.takeIf { validOwner(accountId) }
    }

    fun needsHomeLedger(accountId: String, from: LocalDate, to: LocalDate, nowMs: Long) = accounts.withIdentityLock {
        if (!validOwner(accountId)) return@withIdentityLock false
        val snapshot = cached.value ?: return@withIdentityLock true
        val at = ledgerAt ?: return@withIdentityLock true
        !snapshot.transactionsComplete || snapshot.rangeStart > from.toString() || snapshot.rangeEnd < to.toString() ||
            campusDateTimeOf(at).date != to || nowMs - at !in 0 until 60_000L
    }

    private fun sameBalance(a: CardInfo, b: CardInfo) = a.account == b.account && a.studentNo == b.studentNo &&
        a.balance == b.balance && a.pendingAmount == b.pendingAmount

    private fun updateBalance(card: CardInfo, at: Long) {
        val previous = cached.value
        if (previous == null || !sameBalance(previous.cardInfo, card)) ledgerAt = null
        cached.value = previous?.copy(cardInfo = card, savedAt = at)
            ?: CampusCardSnapshot(cardInfo = card, savedAt = at)
        updateWidget(card, at, null)
    }

    private fun validOwner(accountId: String?) = owner != null && owner == accountId &&
        accounts.ownsSession(epoch, owner)

    override suspend fun load(accountId: String?) = current(accountId)

    private suspend fun publish(accountId: String?, request: Long?, write: () -> Unit) {
        val caller = currentCoroutineContext()
        accounts.withIdentityLock {
            caller.ensureActive()
            // Equality allows the same request to complete after its own balance write.
            if (!validOwner(accountId) || request != null && request < writeRevision) return@withIdentityLock
            write()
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

    // The balance and ledger can complete on either side of a resume/payment refresh.
    fun requestStore(detail: Boolean = false): CampusCardStore {
        val request = accounts.withIdentityLock { ++sequence }
        val detailStart = request.takeIf { detail }
        val home = request.takeUnless { detail }
        return object : CampusCardStore by this@KtorCardMemory {
            override suspend fun persistCard(card: CardInfo, accountId: String?) =
                this@KtorCardMemory.persistCard(card, accountId, home, detailStart)

            override suspend fun persistTransactions(
                transactions: List<Transaction>,
                from: LocalDate,
                to: LocalDate,
                accountId: String?,
            ) = this@KtorCardMemory.persistTransactions(transactions, from, to, accountId, request)

            override suspend fun persist(
                card: CardInfo,
                transactions: List<Transaction>,
                from: LocalDate,
                to: LocalDate,
                accountId: String?,
            ) = this@KtorCardMemory.persist(card, transactions, from, to, accountId, home, detailStart)
        }
    }

    override suspend fun persistCard(card: CardInfo, accountId: String?) =
        persistCard(card, accountId, null)

    private suspend fun persistCard(card: CardInfo, accountId: String?, home: Long?, detailStart: Long? = null) {
        publish(accountId, home) {
            if (detailStart != null && detailStart <= balanceRevision) return@publish
            val at = Clock.System.now().toEpochMilliseconds()
            balanceRevision = detailStart ?: home ?: ++sequence
            if (home == null && detailStart == null) {
                // Failed ledger requests never send a completion. Bound retained cards and
                // stop trusting unidentified standalone completions after eviction.
                if (pending.size == 16) {
                    pending.removeAt(0)
                    droppedPending = true
                }
                pending += card to balanceRevision
            }
            updateBalance(card, at)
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
        home: Long?,
    ) {
        if (!coversCurrentCardPeriod(to)) return
        publish(accountId, home) {
            val previous = cached.value ?: return@publish
            // An unavailable balance must not acquire a new timestamp from a successful ledger request.
            ledgerRevision = home ?: ++sequence
            ledgerAt = Clock.System.now().toEpochMilliseconds()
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
        home: Long?,
        detailStart: Long? = null,
    ) {
        publish(accountId, home) {
            val at = Clock.System.now().toEpochMilliseconds()
            val today = campusDateTimeOf(at).date
            val index = if (home == null && detailStart == null) pending.indexOfFirst { it.first === card } else -1
            // After either an accepted or a superseded balance, this completion can only
            // contribute its independently ordered ledger. Never restore the response card.
            val started = detailStart?.takeIf { it <= writeRevision } ?: pending.getOrNull(index)?.second
            if (started != null) {
                if (index >= 0) pending.removeAt(index)
                val newer = cached.value ?: return@publish
                if (started > ledgerRevision && today in from..to &&
                    newer.cardInfo.account == card.account && newer.cardInfo.studentNo == card.studentNo
                ) {
                    ledgerRevision = started
                    ledgerAt = at.takeIf { sameBalance(newer.cardInfo, card) }
                    cached.value = newer.withTransactions(transactions.toList(), from, to)
                    updateSpending(transactions, from, to)
                }
                return@publish
            }
            if (home == null && detailStart == null && droppedPending) return@publish
            balanceRevision = detailStart ?: home ?: ++sequence
            if (!coversCurrentCardPeriod(to, today)) {
                updateBalance(card, at)
                return@publish
            }
            ledgerRevision = balanceRevision
            ledgerAt = at
            cached.value = CampusCardSnapshot(
                card, transactions.toList(), from.toString(), to.toString(),
                at, transactionsComplete = true,
            )
            updateWidget(card, at, transactions.takeIf { today in from..to })
        }
    }
}
