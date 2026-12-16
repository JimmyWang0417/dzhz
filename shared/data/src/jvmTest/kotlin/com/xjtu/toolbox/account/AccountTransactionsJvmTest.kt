package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 只用内存键值表和合成会话。即使验证或写激活指针失败，也不接触系统凭据库。 */
class AccountTransactionsJvmTest {
    private val originalId = AccountContext.activeAccountId
    private val originalType = AccountContext.activeAccountType
    private val prefs = MemoryStore()
    private val store = AccountStore { prefs }
    private val host = Host()
    private val transactions = AccountTransactions(store, host)
    private val first = Account("fixture-a", "synthetic-a")
    private val second = Account("fixture-b", "synthetic-b", AccountType.POSTGRADUATE)

    @BeforeTest fun setUp() {
        AccountContext.activeAccountId = null
    }

    @AfterTest fun tearDown() {
        AccountContext.activeAccountId = originalId
        AccountContext.activeAccountType = originalType
    }

    private fun activateFirst() {
        store.upsert(first, setActive = true)
        AccountContext.activeAccountId = first.accountId
        host.reconfigureForAccount(AccountContext.suffixFor(first.accountId))
        host.loadIdentityFromAccount(first)
        host.events.clear()
    }

    private fun assertActive(id: String?) {
        assertEquals(id, AccountContext.activeAccountId)
        assertEquals(id, store.activeAccountId())
        assertEquals(id, host.loadedAccountId)
        assertEquals(id?.let(AccountContext::suffixFor), host.suffix)
        assertFalse(host.changing)
    }

    private suspend fun add() = transactions.addAccount("  ${second.accountId} ", second.password, second.accountType)

    @Test fun additionVerifiesInTemporaryNamespaceBeforeSaving() = runBlocking {
        activateFirst()
        host.verify = { candidate ->
            assertTrue(host.changing)
            assertEquals(second.accountId, candidate.accountId)
            assertEquals(second.accountId, host.loadedAccountId)
            assertEquals(first.accountId, store.activeAccountId())
            assertNull(store.get(second.accountId))
            AccountVerification(nickname = "fixture", fpVisitorId = "fake-fp", rsaPublicKey = "fake-public")
        }
        val added = add().getOrThrow()
        assertActive(second.accountId)
        assertEquals("fixture", added.nickname)
        assertEquals("fake-fp", added.fpVisitorId)
        assertEquals("fake-public", added.rsaPublicKey)
        assertTrue(added.rsaKeyTime > 0 && added.lastUsedAt > 0)
        assertEquals(second.accountType, store.activeAccount()?.accountType)
        assertEquals(listOf("clear", "web", "bind", "load", "detect", "verify", "refresh", "added"), host.events)
        assertTrue(add().isFailure)
        assertTrue(transactions.addAccount(" ", first.password, first.accountType).isFailure)
        assertEquals(1, host.events.count { it == "verify" })
    }

    @Test fun rejectedVerificationRestoresPreviousAndKeepsRetainedData() = runBlocking {
        activateFirst()
        host.verify = { error("synthetic rejection") }
        assertTrue(add().isFailure)
        assertActive(first.accountId)
        assertNull(store.get(second.accountId))
        assertEquals(2, host.events.count { it == "web" })
        assertEquals(listOf(Triple(second.accountId, false, setOf("retained"))), host.wipes)
        assertEquals(0, host.events.count { it == "refresh" })
    }

    @Test fun cancelledVerificationCleansUpAndRethrowsEvenIfCleanupFails() = runBlocking {
        host.verify = { throw CancellationException("synthetic cancellation") }
        host.failWipe = true
        val failure = assertFailsWith<CancellationException> { add() }
        // Coroutine stack-trace recovery may wrap the original cancellation at a suspension point.
        val cleanup = generateSequence<Throwable>(failure) { it.cause }.flatMap { it.suppressedExceptions.asSequence() }
        assertEquals("synthetic cleanup failure", cleanup.single().message)
        assertActive(null)
        assertTrue(store.isEmpty())
        assertEquals(1, host.wipes.size)
    }

    @Test fun failedPointerWriteRevertsNewRowAndRestoresOldIdentity() = runBlocking {
        activateFirst()
        prefs.rejectNextPointer = true
        assertTrue(add().exceptionOrNull() is SecureStoreUnavailable)
        assertActive(first.accountId)
        assertEquals(listOf(first.accountId), store.list().map { it.accountId })
        assertEquals(1, host.wipes.size)
    }

    @Test fun switchIsIdempotentAndRollsBackWhenActivationFails() = runBlocking {
        activateFirst()
        store.upsert(second)
        assertNull(transactions.switchTo("absent"))
        transactions.switchTo(first.accountId)
        assertTrue(store.activeAccount()!!.lastUsedAt > 0)
        assertTrue(host.events.isEmpty())
        prefs.rejectNextPointer = true
        assertFailsWith<SecureStoreUnavailable> { transactions.switchTo(second.accountId) }
        assertActive(first.accountId)
        transactions.switchTo(second.accountId)
        assertActive(second.accountId)
        assertTrue(store.activeAccount()!!.lastUsedAt > 0)
        assertTrue(host.wipes.isEmpty())
    }

    @Test fun passwordWaitsForVerificationAndOnlyUpdatesCurrentSession() = runBlocking {
        activateFirst()
        val release = CompletableDeferred<Unit>()
        host.verify = { release.await(); AccountVerification() }
        val adding = async(start = CoroutineStart.UNDISPATCHED) { add() }
        val updating = async(start = CoroutineStart.UNDISPATCHED) {
            transactions.updatePassword(first.accountId, "synthetic-new")
        }
        assertFalse(updating.isCompleted)
        assertTrue(store.get(first.accountId)?.password == first.password)
        release.complete(Unit)
        adding.await().getOrThrow()
        updating.await()
        assertTrue(store.get(first.accountId)?.password == "synthetic-new")
        assertEquals(0, host.confirmations)
        transactions.updatePassword(second.accountId, second.password)
        assertEquals(1, host.confirmations)
        assertActive(second.accountId)
    }

    @Test fun logoutClearsLiveSessionAndRetainsRowsAndCaches() = runBlocking {
        activateFirst()
        transactions.logoutCurrent()
        transactions.logoutCurrent()
        assertActive(null)
        assertEquals(listOf("auth", "web", "clear", "anonymous", "refresh"), host.events)
        assertTrue(host.wipes.isEmpty())
        assertEquals(1, store.list().size)
    }

    @Test fun removalHonoursCacheChoiceAndFallsBackToRemainingThenAnonymous() = runBlocking {
        activateFirst()
        store.upsert(second)
        assertFalse(transactions.removeAccount("absent", deleteCache = true))
        assertTrue(transactions.removeAccount(second.accountId, deleteCache = false))
        assertActive(first.accountId)
        assertEquals(Triple(second.accountId, true, emptySet()), host.wipes.single())
        assertFalse("auth" in host.events)
        store.upsert(second)
        assertTrue(transactions.removeAccount(first.accountId, deleteCache = true))
        assertActive(second.accountId)
        assertEquals(Triple(first.accountId, false, emptySet()), host.wipes.last())
        assertTrue(transactions.removeAccount(second.accountId, deleteCache = true))
        assertActive(null)
        assertTrue(store.isEmpty())
        assertEquals(2, host.events.count { it == "auth" })
    }

    @Test fun realCancellationWhileVerifyingCompletesRollbackBeforeUnlocking() = runBlocking {
        activateFirst()
        host.verify = { awaitCancellation() }
        val operation = launch(start = CoroutineStart.UNDISPATCHED) { add() }
        assertTrue(host.changing)
        operation.cancelAndJoin()
        assertActive(first.accountId)
        assertNull(store.get(second.accountId))
        assertEquals(1, host.wipes.size)
        transactions.updatePassword(first.accountId, first.password)
        assertEquals(1, host.confirmations)
    }

    @Test fun rejectedTableWriteCannotChangeTheActiveSessionOrPassword() = runBlocking {
        activateFirst()
        prefs.rejectTable = true
        assertTrue(add().exceptionOrNull() is SecureStoreUnavailable)
        assertActive(first.accountId)
        assertNull(store.get(second.accountId))
        assertFailsWith<SecureStoreUnavailable> { transactions.updatePassword(first.accountId, "synthetic-new") }
        assertTrue(store.activeAccount()?.password == first.password)
        assertEquals(0, host.confirmations)
    }

    private suspend fun profile(
        verify: suspend () -> AccountVerification = { AccountVerification() },
        adopt: (String) -> Unit = { host.reconfigureForAccount(it) },
    ) = transactions.loginFromProfile(
        first.accountId, "synthetic-renewed", first.accountType,
        verify = verify,
        adoptAnonymousSession = adopt,
        discardPreparedCredentials = { host.events += "discard" },
        onCommitted = { account -> host.events += "finish"; account.accountId },
    )

    @Test fun profileVerifiesBeforeAdoptingAndReusesExistingMetadata() = runBlocking {
        store.upsert(first.copy(nickname = "fixture", fpVisitorId = "fake-fp", rsaPublicKey = "fake-public"))
        val id = profile(
            verify = {
                assertNull(store.activeAccountId())
                assertTrue(store.get(first.accountId)?.password == first.password)
                host.events += "verify"
                AccountVerification()
            },
            adopt = {
                assertTrue(store.activeAccount()?.password == "synthetic-renewed")
                host.reconfigureForAccount(it)
            },
        )
        assertActive(id)
        assertEquals(listOf("verify", "web", "bind", "load", "finish"), host.events)
        val saved = store.activeAccount()!!
        assertEquals("fixture", saved.nickname)
        assertEquals("fake-fp", saved.fpVisitorId)
        assertEquals("fake-public", saved.rsaPublicKey)
        assertEquals(0L, saved.rsaKeyTime)
        profile(adopt = { error("same-account refresh must not migrate") })
        assertActive(id)
    }

    @Test fun profileFailureDiscardsPreparedCredentialsAndDoesNotAdopt() = runBlocking {
        assertFailsWith<IllegalStateException> { profile(verify = { error("synthetic rejection") }) }
        assertEquals(listOf("discard"), host.events)
        assertTrue(store.isEmpty())
        assertActive(null)
        store.upsert(first)
        prefs.rejectNextPointer = true
        assertFailsWith<SecureStoreUnavailable> { profile() }
        assertTrue(store.get(first.accountId)?.password == first.password)
        assertActive(null)
        assertEquals(2, host.events.count { it == "discard" })
        assertFalse("bind" in host.events)
    }

    @Test fun failedAnonymousAdoptionLeavesVerifiedRowInactive() = runBlocking {
        assertFailsWith<IllegalStateException> {
            profile(adopt = { host.reconfigureForAccount(it); error("synthetic migration failure") })
        }
        assertActive(null)
        assertTrue(store.get(first.accountId)?.password == "synthetic-renewed")
        assertEquals("discard", host.events.last())
        assertFalse("finish" in host.events)
    }

    @Test fun staleProfileAttemptCannotReplaceAnotherActiveAccount() = runBlocking {
        add().getOrThrow()
        var verified = false
        assertFailsWith<IllegalStateException> { profile(verify = { verified = true; AccountVerification() }) }
        assertFalse(verified)
        assertActive(second.accountId)
        assertNull(store.get(first.accountId))
    }

    private class Host : AccountTransactionHost {
        val events = mutableListOf<String>()
        val wipes = mutableListOf<Triple<String, Boolean, Set<String>>>()
        var verify: suspend (Account) -> AccountVerification = { AccountVerification() }
        var suffix: String? = null
        var changing = false
        var failWipe = false
        var confirmations = 0
        override var loadedAccountId: String? = null
        override fun onIdentityChanging(changing: Boolean) { this.changing = changing }
        override fun clearInMemorySessionState() { events += "clear"; loadedAccountId = null }
        override fun clearWebStorage() { events += "web" }
        override fun reconfigureForAccount(suffix: String) { events += "bind"; this.suffix = suffix }
        override fun reconfigureForAnonymous() { events += "anonymous"; suffix = null }
        override fun loadIdentityFromAccount(account: Account) {
            check(AccountContext.activeAccountId == account.accountId)
            check(suffix == AccountContext.suffixFor(account.accountId))
            loadedAccountId = account.accountId
            events += "load"
        }
        override suspend fun ensureCampusDetected() { events += "detect" }
        override suspend fun verifyAccount(account: Account): AccountVerification {
            events += "verify"
            return verify(account)
        }
        override fun updateActivePassword(accountId: String, newPassword: String) {
            check(accountId == loadedAccountId)
            confirmations++
        }
        override fun clearCurrentAuth() { events += "auth" }
        override suspend fun existingAccountData(accountId: String) = setOf("retained")
        override suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean, keep: Set<String>) {
            wipes += Triple(accountId, cookiesOnly, keep)
            if (failWipe) error("synthetic cleanup failure")
        }
        override fun refreshNotifications() { events += "refresh" }
        override suspend fun onActivated(account: Account, added: Boolean) {
            events += if (added) "added" else "switched"
        }
    }

    private class MemoryStore : KeyValueStore {
        private val values = mutableMapOf<String, String?>()
        var rejectNextPointer = false
        var rejectTable = false
        override fun getString(key: String) = values[key]
        override fun putString(key: String, value: String?) {
            if (key == "accounts" && rejectTable) throw SecureStoreUnavailable("test", -1)
            if (key == "active_account" && rejectNextPointer) {
                rejectNextPointer = false
                throw SecureStoreUnavailable("test", -1)
            }
            values[key] = value
        }
        override fun remove(key: String) { values.remove(key) }
        override fun contains(key: String) = key in values
        override fun clear() = values.clear()
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) = error("unexpected")
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = error("unexpected")
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = error("unexpected")
    }
}
