package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.card.*
import com.xjtu.toolbox.account.KtorAccounts
import kotlin.time.Clock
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

    override suspend fun persistCard(card: CardInfo, accountId: String?) {
        lock.withLock {
            if (!validOwner(accountId)) return@withLock
            cached.value = current(accountId)?.copy(cardInfo = card)
                ?: CampusCardSnapshot(cardInfo = card, savedAt = Clock.System.now().toEpochMilliseconds())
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
            cached.value = CampusCardSnapshot(card, transactions.toList(), from.toString(), to.toString(),
                Clock.System.now().toEpochMilliseconds(), transactionsComplete = true)
        }
    }
}
