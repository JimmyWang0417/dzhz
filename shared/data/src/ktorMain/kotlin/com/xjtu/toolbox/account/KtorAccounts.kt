package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The UI only sees committed identities. The pending account and its cookies stay private. */
internal class AccountSnapshot(
    val active: Account? = null,
    val accounts: List<Account> = emptyList(),
    val epoch: Long = AccountContext.switchEpoch,
    val ready: Boolean = false,
    val unavailable: Boolean = false,
)

internal class KtorAccounts(
    private val store: AccountStore = AccountStore(),
    private val clearBrowser: () -> Unit,
    private val clearMemory: () -> Unit,
    private val deleteData: (String) -> Unit,
    private val clientFactory: () -> CasClient = { CasClient.create() },
) : AccountsController {
    val mfa = MfaCoordinator()
    private val updates = MutableStateFlow(AccountSnapshot())
    val state = updates.asStateFlow()
    private val lock = Mutex()
    private var session: CampusSession? = null
    private val committed = MutableStateFlow<CampusSession?>(null)

    private fun detach() {
        committed.value = null
        session?.close()
        session = null
        AccountContext.advanceSwitchEpoch()
        clearMemory()
    }

    private fun newSession(account: Account) = CampusSession(account, mfa, clientFactory())

    private val host = object : AccountTransactionHost {
        override val loadedAccountId get() = session?.account?.accountId
        override fun clearInMemorySessionState() = detach()
        override fun clearWebStorage() = clearBrowser()
        override fun reconfigureForAccount(suffix: String) = Unit // No disk-backed cookie jars.
        override fun reconfigureForAnonymous() { AccountContext.activeAccountType = AccountType.UNDERGRADUATE }
        override fun loadIdentityFromAccount(account: Account) {
            if (session?.account?.accountId != account.accountId) {
                session?.close()
                session = newSession(account)
            }
        }
        override fun clearCurrentAuth() { session?.close() }
        override fun updateActivePassword(accountId: String, newPassword: String) {
            val previous = checkNotNull(session).account
            check(previous.accountId == accountId)
            CasGate.forgetRejected(accountId)
            detach()
            session = newSession(previous.copy(password = newPassword))
        }
        override suspend fun verifyAccount(account: Account): AccountVerification {
            CasGate.forgetRejected(account.accountId)
            return checkNotNull(session).verify(includeYwtb = true)
        }

        // Verification writes no files. Never erase retained data on a failed re-add.
        override suspend fun existingAccountData(accountId: String) = setOf(accountId)
        override suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean, keep: Set<String>) {
            if (!cookiesOnly && accountId !in keep) deleteData(accountId)
        }
    }
    private val transactions = AccountTransactions(store, host)

    private fun publish() {
        val rows = store.list().map { it.copy(password = "", rsaPublicKey = null, fpVisitorId = null) }
        val current = session
        val active = rows.firstOrNull { it.accountId == current?.account?.accountId }
        committed.value = current.takeIf { active != null }
        updates.value = AccountSnapshot(active, rows, ready = true)
    }

    private suspend fun <T> change(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                try { block() } finally { publish() }
            } catch (failure: SecureStoreUnavailable) {
                updates.value = AccountSnapshot(state.value.active, state.value.accounts, ready = true, unavailable = true)
                throw failure
            }
        }
    }

    suspend fun restore() {
        try {
            change {
                if (state.value.ready && !state.value.unavailable) return@change
                val active = store.activeAccount()
                if (active != null && session?.account?.accountId != active.accountId) {
                    transactions.switchTo(active.accountId)
                }
            }
        } catch (_: SecureStoreUnavailable) {
            // The shared screen exposes an explicit retry. Never replace the vault with an empty table.
        }
    }

    override fun accountList(): List<Account> = state.value.accounts

    suspend fun loginFromProfile(user: String, password: String, type: AccountType) = change {
        val id = user.trim()
        var pending: CampusSession? = null
        transactions.loginFromProfile(id, password, type,
            verify = {
                CasGate.forgetRejected(id)
                val saved = store.get(id)
                val candidate = (saved ?: Account(id)).copy(password = password, accountType = type)
                newSession(candidate).also { pending = it }.verify(includeYwtb = false)
            },
            adoptAnonymousSession = {
                detach()
                session = pending
                pending = null
            },
            discardPreparedCredentials = { pending?.close() },
            onCommitted = {
                pending?.let { verified ->
                    detach()
                    session = verified
                }
            },
        )
    }

    override suspend fun switchTo(accountId: String) = change { transactions.switchTo(accountId) }
    override suspend fun addAccount(username: String, password: String, accountType: AccountType) =
        change { transactions.addAccount(username, password, accountType) }
    override suspend fun updatePassword(accountId: String, newPassword: String) =
        change { transactions.updatePassword(accountId, newPassword) }
    override suspend fun removeAccount(accountId: String, deleteCache: Boolean) =
        change { transactions.removeAccount(accountId, deleteCache) }
    suspend fun logout() = change { transactions.logoutCurrent() }

    suspend fun request(epoch: Long, url: String, body: String?, interactive: Boolean): String {
        val owner = committed.value ?: throw AuthExpiredException()
        if (AccountContext.switchEpoch != epoch) throw AccountSwitchedException("")
        val result = owner.request(url, body, interactive)
        if (committed.value !== owner || AccountContext.switchEpoch != epoch) throw AccountSwitchedException("")
        return result
    }
}
