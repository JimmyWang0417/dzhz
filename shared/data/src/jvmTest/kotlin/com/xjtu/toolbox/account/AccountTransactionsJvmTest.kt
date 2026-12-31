package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
    private val verifier = Verifier()
    private val transactions = AccountTransactions(store, host, verifier)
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

    @Test fun additionVerifiesWithoutTouchingTheCurrentAccount() = runBlocking {
        activateFirst()
        verifier.verify = { candidate ->
            assertTrue(host.changing)
            assertEquals(second.accountId, candidate.accountId)
            assertEquals(first.accountId, AccountContext.activeAccountId)
            assertEquals(first.accountId, host.loadedAccountId)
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
        // 先发布网页存储的清理屏障，再换身份；清内存状态时探测结果也没了，换完补测
        assertEquals(listOf("stop logins", "detect", "verify+ywtb", "web", "clear", "adopt", "load", "refresh", "detect", "added"), host.events)
        assertTrue(add().isFailure)
        assertTrue(transactions.addAccount(" ", first.password, first.accountType).isFailure)
        assertEquals(1, host.events.count { it == "verify+ywtb" })
    }

    @Test fun rejectedVerificationLeavesEverythingAsItWas() = runBlocking {
        activateFirst()
        verifier.verify = { error("synthetic rejection") }
        assertTrue(add().isFailure)
        assertActive(first.accountId)
        assertNull(store.get(second.accountId))
        assertTrue(host.wipes.isEmpty())
        assertEquals(listOf("stop logins", "detect", "verify+ywtb", "discard", "add failed"), host.events)
    }

    @Test fun cancelledVerificationIsRethrownEvenIfDiscardingFails() = runBlocking {
        verifier.verify = { throw CancellationException("synthetic cancellation") }
        verifier.failDiscard = true
        assertFailsWith<CancellationException> { add() }
        assertActive(null)
        assertTrue(store.isEmpty())
        assertFalse("add failed" in host.events)
    }

    @Test fun failedPointerWriteRevertsNewRowAndKeepsOldIdentity() = runBlocking {
        activateFirst()
        prefs.rejectNextPointer = true
        assertTrue(add().exceptionOrNull() is SecureStoreUnavailable)
        assertActive(first.accountId)
        assertEquals(listOf(first.accountId), store.list().map { it.accountId })
        assertTrue("discard" in host.events)
        assertFalse("adopt" in host.events)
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
        verifier.verify = { release.await(); AccountVerification() }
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
        assertEquals(second.accountId to true, host.wipes.single())
        assertFalse("auth" in host.events)
        store.upsert(second)
        assertTrue(transactions.removeAccount(first.accountId, deleteCache = true))
        assertActive(second.accountId)
        assertEquals(first.accountId to false, host.wipes.last())
        assertTrue(transactions.removeAccount(second.accountId, deleteCache = true))
        assertActive(null)
        assertTrue(store.isEmpty())
        assertEquals(2, host.events.count { it == "auth" })
        assertEquals(3, host.events.count { it == "removed" })
    }

    /** 正在用的会话要先关掉再清文件，否则它会把旧 cookie 写回来。 */
    @Test fun activeAccountIsLeftBeforeItsFilesAreWiped() = runBlocking {
        activateFirst()
        host.onWipe = { assertNull(AccountContext.activeAccountId); assertNull(host.suffix); assertNull(store.activeAccount()) }
        assertTrue(transactions.removeAccount(first.accountId, deleteCache = true))
        assertEquals(1, host.wipes.size)
    }

    @Test fun incompleteRemovalKeepsTheAccountUsableAndCanBeRetried() = runBlocking {
        activateFirst()
        store.upsert(second)
        host.onWipe = { error("synthetic cleanup failure") }
        assertFailsWith<IllegalStateException> { transactions.removeAccount(first.accountId, deleteCache = true) }
        assertActive(first.accountId)
        assertEquals(2, store.list().size)
        assertTrue("remove failed" in host.events)
        host.onWipe = {}
        assertTrue(transactions.removeAccount(first.accountId, deleteCache = true))
        assertActive(second.accountId)
    }

    @Test fun rejectedRowRemovalKeepsTheAccount() = runBlocking {
        activateFirst()
        prefs.rejectTable = true
        assertFailsWith<SecureStoreUnavailable> { transactions.removeAccount(first.accountId, deleteCache = false) }
        assertActive(first.accountId)
        assertEquals(1, store.list().size)
    }

    /** 网页服务端：激活指针归桌面版，自己记在别处；删掉当前账号后回到未登录。 */
    @Test fun separatePointerLeavesTheStoredOneAloneAndRemovalCanEndUpSignedOut() = runBlocking {
        store.upsert(first, setActive = true)
        store.upsert(second)
        var remembered: String? = null
        val served = AccountTransactions(store, host, verifier, switchToRemaining = false, pointer = object : ActiveAccountPointer {
            override fun set(account: Account) { remembered = account.accountId }
            override fun clear() { remembered = null }
        })
        served.switchTo(second.accountId)
        assertEquals(second.accountId, remembered)
        assertEquals(second.accountId, AccountContext.activeAccountId)
        assertEquals(first.accountId, store.activeAccountId())
        // 先撤「重启后恢复谁」再删记录，中途被杀也不会又恢复成它
        prefs.onTableWrite = { assertNull(remembered) }
        served.removeAccount(second.accountId, deleteCache = false)
        prefs.onTableWrite = {}
        assertNull(remembered)
        assertNull(AccountContext.activeAccountId)
        assertEquals(first.accountId, store.activeAccountId())
    }

    /** 账号页随账号重建，页面没了事务也要做完。 */
    @Test fun ownedTransactionOutlivesItsCaller() = runBlocking {
        activateFirst()
        val release = CompletableDeferred<Unit>()
        verifier.verify = { release.await(); AccountVerification() }
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val owned = AccountTransactions(store, host, verifier, scope = owner)
        val page = launch(start = CoroutineStart.UNDISPATCHED) { owned.addAccount(second.accountId, second.password, second.accountType) }
        page.cancelAndJoin()
        release.complete(Unit)
        owner.coroutineContext[Job]!!.children.forEach { it.join() }
        assertActive(second.accountId)
    }

    @Test fun realCancellationWhileVerifyingDiscardsBeforeUnlocking() = runBlocking {
        activateFirst()
        verifier.verify = { awaitCancellation() }
        val operation = launch(start = CoroutineStart.UNDISPATCHED) { add() }
        assertTrue(host.changing)
        operation.cancelAndJoin()
        assertActive(first.accountId)
        assertNull(store.get(second.accountId))
        assertEquals("discard", host.events.last())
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

    private suspend fun login() = transactions.login(Account(" ${first.accountId} ", "synthetic-renewed", first.accountType)) { account ->
        host.events += "finish"
        account.accountId
    }

    @Test fun loginVerifiesBeforeAdoptingAndReusesExistingMetadata() = runBlocking {
        store.upsert(first.copy(nickname = "fixture", fpVisitorId = "fake-fp", rsaPublicKey = "fake-public", rsaKeyTime = 7))
        verifier.verify = { candidate ->
            assertNull(store.activeAccountId())
            assertTrue(store.get(first.accountId)?.password == first.password)
            // 指纹换了会被学校当成新设备，多要一次短信
            assertEquals("fake-fp", candidate.fpVisitorId)
            assertEquals("synthetic-renewed", candidate.password)
            AccountVerification()
        }
        assertActive(login())
        assertEquals(listOf("detect", "verify", "web", "adopt", "load", "refresh", "finish"), host.events)
        val saved = store.activeAccount()!!
        assertEquals("synthetic-renewed", saved.password)
        assertEquals("fixture", saved.nickname)
        assertEquals("fake-fp", saved.fpVisitorId)
        assertEquals("fake-public", saved.rsaPublicKey)
        assertEquals(7L, saved.rsaKeyTime)
        // 同一个账号重新登录不算换人，界面状态留着
        verifier.verify = { AccountVerification() }
        assertActive(login())
        assertFalse("clear" in host.events)
        assertTrue(host.ownerChanges.none { it })
    }

    /** 沿用存着的公钥时不顺延有效期：学校换了公钥，旧的会把正确密码也加密成错的。 */
    @Test fun cachedKeyKeepsItsAgeUntilItIsFetchedAgain() = runBlocking {
        val fetchedAt = System.currentTimeMillis() - 3_600_000L
        store.upsert(first.copy(rsaPublicKey = "cached-key", rsaKeyTime = fetchedAt))
        verifier.verify = { AccountVerification(rsaPublicKey = it.rsaPublicKey) }
        login()
        assertEquals(fetchedAt, store.activeAccount()?.rsaKeyTime)
        verifier.verify = { AccountVerification(rsaPublicKey = "new-key") }
        login()
        assertTrue(store.activeAccount()!!.rsaKeyTime > fetchedAt)
    }

    @Test fun failedLoginSavesNothing() = runBlocking {
        verifier.verify = { error("synthetic rejection") }
        assertFailsWith<IllegalStateException> { login() }
        assertEquals("discard", host.events.last())
        assertTrue(store.isEmpty())
        assertActive(null)

        store.upsert(first)
        verifier.verify = { AccountVerification() }
        prefs.rejectNextPointer = true
        assertFailsWith<SecureStoreUnavailable> { login() }
        assertTrue(store.get(first.accountId)?.password == first.password)
        assertActive(null)
        assertFalse("adopt" in host.events)
    }

    @Test fun failedAdoptionLeavesVerifiedRowInactive() = runBlocking {
        verifier.failAdopt = true
        assertFailsWith<IllegalStateException> { login() }
        assertActive(null)
        assertTrue(store.get(first.accountId)?.password == "synthetic-renewed")
        assertEquals("discard", host.events.last())
        assertFalse("finish" in host.events)
    }

    @Test fun staleLoginAttemptCannotReplaceAnotherActiveAccount() = runBlocking {
        add().getOrThrow()
        assertFailsWith<IllegalStateException> { login() }
        assertFalse("verify" in host.events)
        assertActive(second.accountId)
        assertNull(store.get(first.accountId))
    }

    /** 验证用的会话接过来后，当作宿主已经换绑到这个账号。 */
    private inner class Verifier : AccountVerifier {
        var verify: suspend (Account) -> AccountVerification = { AccountVerification() }
        var failAdopt = false
        var failDiscard = false

        override suspend fun verify(account: Account, withYwtb: Boolean): AccountVerification {
            host.events += if (withYwtb) "verify+ywtb" else "verify"
            return verify(account)
        }

        override fun adopt(account: Account) {
            host.events += "adopt"
            host.suffix = AccountContext.suffixFor(account.accountId)
            if (failAdopt) error("synthetic migration failure")
        }

        override fun discard() {
            host.events += "discard"
            if (failDiscard) error("synthetic discard failure")
        }
    }

    private class Host : AccountTransactionHost {
        val events = mutableListOf<String>()
        val wipes = mutableListOf<Pair<String, Boolean>>()
        val ownerChanges = mutableListOf<Boolean>()
        var onWipe: () -> Unit = {}
        var suffix: String? = null
        var changing = false
        var confirmations = 0
        override var loadedAccountId: String? = null

        override fun onIdentityChanging(changing: Boolean) { this.changing = changing }
        override fun clearInMemorySessionState() { events += "clear"; loadedAccountId = null }
        override fun clearWebStorage(ownerChanged: Boolean) { events += "web"; ownerChanges += ownerChanged }
        override fun reconfigureForAccount(suffix: String) { events += "bind"; this.suffix = suffix }
        override fun reconfigureForAnonymous() { events += "anonymous"; suffix = null }
        override fun loadIdentityFromAccount(account: Account) {
            check(AccountContext.activeAccountId == account.accountId)
            check(suffix == AccountContext.suffixFor(account.accountId))
            loadedAccountId = account.accountId
            events += "load"
        }
        override suspend fun ensureCampusDetected() { events += "detect" }
        override fun cancelPendingLogins() { events += "stop logins" }
        override fun updateActivePassword(accountId: String, newPassword: String) {
            check(accountId == loadedAccountId)
            confirmations++
        }
        override fun clearCurrentAuth() { events += "auth" }
        override suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean) {
            wipes += accountId to cookiesOnly
            onWipe()
        }
        override fun refreshNotifications() { events += "refresh" }
        override suspend fun onActivated(account: Account, added: Boolean) { events += if (added) "added" else "switched" }
        override suspend fun onRemoved(account: Account, deleteCache: Boolean) { events += "removed" }
        override fun onAddFailure(error: Throwable) { events += "add failed" }
        override fun onRemoveFailure(error: Throwable) { events += "remove failed" }
    }

    private class MemoryStore : KeyValueStore {
        private val values = mutableMapOf<String, String?>()
        var rejectNextPointer = false
        var rejectTable = false
        var onTableWrite: () -> Unit = {}
        override fun getString(key: String) = values[key]
        override fun putString(key: String, value: String?) {
            if (key == "accounts") onTableWrite()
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
