package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.card.*
import com.xjtu.toolbox.account.KtorAccounts
import kotlin.time.Clock
import com.xjtu.toolbox.widget.BalanceCardStore
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

internal class PhoneCard private constructor(
    private val store: CardMemory,
    source: CampusCardSource,
) : CampusCardSource by source {
    constructor(accounts: KtorAccounts, epoch: Long, owner: String?) : this(accounts, epoch, CardMemory(epoch, owner))
    private constructor(accounts: KtorAccounts, epoch: Long, store: CardMemory) :
        this(store, accounts.campusCard(epoch, store))

    fun homeSnapshot(accountId: String) = store.current(accountId)
}

private class CardMemory(private val epoch: Long, private val owner: String?) : CampusCardStore {
    // Session IDs are transient. Never persist a user's transactions under a reusable file name.
    private val lock = Mutex()
    private val cached = androidx.compose.runtime.mutableStateOf<CampusCardSnapshot?>(null)

    fun current(accountId: String?): CampusCardSnapshot? =
        cached.value?.takeIf { validOwner(accountId) }

    private fun validOwner(accountId: String?) = owner != null && owner == accountId &&
        owner == AccountContext.activeAccountId && epoch == AccountContext.switchEpoch

    override suspend fun load(accountId: String?) = lock.withLock { current(accountId) }

    private fun updateWidget(card: CardInfo, at: Long, transactions: List<Transaction>?) {
        val account = owner ?: return
        val date = campusDateTimeOf(at).date
        try {
            BalanceCardStore(account).update(card.balance.toFloat(), at, date,
                transactions?.let { todaySummaryOf(it, date) }) { validOwner(account) }
        } catch (_: Exception) {
            // A launcher cache failure must not discard a successful card query.
            return
        }
        if (validOwner(account)) Host.post("updateForms", "BalanceCard")
    }

    override suspend fun persistCard(card: CardInfo, accountId: String?) {
        lock.withLock {
            if (!validOwner(accountId)) return@withLock
            val at = Clock.System.now().toEpochMilliseconds()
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
    ) {
        if (!coversCurrentCardPeriod(to)) return persistCard(card, accountId)
        lock.withLock {
            if (!validOwner(accountId)) return@withLock
            val at = Clock.System.now().toEpochMilliseconds()
            cached.value = CampusCardSnapshot(card, transactions.toList(), from.toString(), to.toString(),
                at, transactionsComplete = true)
            val today = campusDateTimeOf(at).date
            updateWidget(card, at, transactions.takeIf { today in from..to })
        }
    }
}
