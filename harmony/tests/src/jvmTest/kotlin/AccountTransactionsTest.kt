package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class AccountTransactionsTest {
    private val originalId = AccountContext.activeAccountId
    private val originalType = AccountContext.activeAccountType
    private val vault = SyntheticAccountVault()
    private val store = AccountStore { vault }
    private val firstId = "fixture-current"
    private val secondId = "fixture-candidate"
    private val host = Host()
    private val verifier = Verifier()
    private val transactions = AccountTransactions(store, host, verifier)

    @BeforeTest fun setup() {
        store.upsert(Account(firstId), setActive = true)
        AccountContext.activeAccountId = firstId
    }

    @AfterTest fun cleanup() {
        AccountContext.activeAccountId = originalId
        AccountContext.activeAccountType = originalType
    }

    @Test fun isolatedVerificationAdoptsOnlyAfterBothVaultWrites() = runBlocking {
        verifier.verify = {
            assertEquals(firstId, host.loadedAccountId)
            assertEquals(firstId, AccountContext.activeAccountId)
            assertEquals(firstId, store.activeAccountId())
            assertNull(store.get(secondId))
            AccountVerification(nickname = "fixture")
        }
        val account = add().getOrThrow()
        assertEquals("fixture", account.nickname)
        assertEquals(secondId, AccountContext.activeAccountId)
        assertEquals(secondId, host.loadedAccountId)
        assertEquals(listOf("verify", "web", "clear", "adopt", "load"), host.events)
    }

    @Test fun cancellingIsolatedVerificationDiscardsOnlyTheCandidate() = runBlocking {
        val started = CompletableDeferred<Unit>()
        verifier.verify = {
            started.complete(Unit)
            awaitCancellation()
        }
        val adding = launch(start = CoroutineStart.UNDISPATCHED) { add() }
        started.await()
        adding.cancelAndJoin()
        assertEquals(listOf("verify", "discard"), host.events)
        assertEquals(firstId, host.loadedAccountId)
        assertEquals(firstId, AccountContext.activeAccountId)
        assertEquals(firstId, store.activeAccountId())
        assertNull(store.get(secondId))
    }

    @Test fun failedActivationRemovalRestoresTheRowBeforeAnyCleanup() = runBlocking {
        vault.rejectActivationRemoval = true
        assertFailsWith<SecureStoreUnavailable> { transactions.removeAccount(firstId, deleteCache = true) }
        assertFalse("wipe" in host.events)
        assertEquals(firstId, store.activeAccount()?.accountId)
        assertEquals(firstId, host.loadedAccountId)
        assertEquals(firstId, AccountContext.activeAccountId)

        host.events.clear()
        vault.rejectActivationRemoval = false
        assertTrue(transactions.removeAccount(firstId, deleteCache = true))
        assertNull(store.activeAccountId())
        assertNull(AccountContext.activeAccountId)
        assertEquals(listOf("auth", "web", "clear", "wipe"), host.events)
    }

    private suspend fun add() = transactions.addAccount(secondId, "synthetic", AccountType.POSTGRADUATE)

    private inner class Host : AccountTransactionHost {
        val events = mutableListOf<String>()
        override var loadedAccountId: String? = firstId
        override fun clearInMemorySessionState() {
            events += "clear"
            loadedAccountId = null
        }
        override fun clearWebStorage(ownerChanged: Boolean) { events += "web" }
        override fun reconfigureForAccount(suffix: String) = Unit
        override fun reconfigureForAnonymous() = Unit
        override fun loadIdentityFromAccount(account: Account) {
            events += "load"
            loadedAccountId = account.accountId
        }
        override fun clearCurrentAuth() { events += "auth" }
        override fun updateActivePassword(accountId: String, newPassword: String) = Unit
        override suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean) {
            assertNotNull(store.get(accountId))
            events += "wipe"
        }
    }

    private inner class Verifier : AccountVerifier {
        var verify: suspend () -> AccountVerification = { AccountVerification() }
        override suspend fun verify(account: Account, withYwtb: Boolean): AccountVerification {
            host.events += "verify"
            return verify()
        }
        override fun adopt(account: Account) {
            assertEquals(secondId, store.activeAccountId())
            assertEquals(secondId, store.get(secondId)?.accountId)
            host.events += "adopt"
        }
        override fun discard() { host.events += "discard" }
    }
}

internal class SyntheticAccountVault : KeyValueStore {
    var locked = false
    var rejectTableWrite = false
    var rejectActivationWrite = false
    var rejectActivationRemoval = false
    private val values = mutableMapOf<String, String?>()

    override fun getString(key: String): String? {
        if (locked) throw SecureStoreUnavailable("query", -1)
        return values[key]
    }
    override fun putString(key: String, value: String?) {
        if (locked || (key == "accounts" && rejectTableWrite) || (key == "active_account" && rejectActivationWrite)) {
            throw SecureStoreUnavailable("write", -1)
        }
        values[key] = value
    }
    override fun remove(key: String) {
        if (locked || (key == "active_account" && rejectActivationRemoval)) {
            throw SecureStoreUnavailable("remove", -1)
        }
        values.remove(key)
    }
    override fun contains(key: String) = key in values
    override fun clear() = values.clear()
    override fun getBoolean(key: String, default: Boolean) = default
    override fun putBoolean(key: String, value: Boolean) = error("unexpected")
    override fun getInt(key: String, default: Int) = default
    override fun putInt(key: String, value: Int) = error("unexpected")
    override fun getStringSet(key: String): Set<String>? = null
    override fun putStringSet(key: String, value: Set<String>) = error("unexpected")
}
