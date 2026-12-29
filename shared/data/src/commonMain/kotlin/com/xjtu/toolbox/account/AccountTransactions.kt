package com.xjtu.toolbox.account

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Clock

/** 验证成功后由会话层返回。账号、密码和类型仍取自本次提交，避免串号。 */
class AccountVerification(
    val nickname: String? = null,
    val fpVisitorId: String? = null,
    val rsaPublicKey: String? = null,
)

/**
 * 由宿主实现会话、网页存储和本地文件操作。回调在事务锁内执行，不能重入账号事务。
 * [reconfigureForAccount] 和 [reconfigureForAnonymous] 负责换绑会话并推进账号代数。
 */
interface AccountTransactionHost {
    val loadedAccountId: String?
    fun clearInMemorySessionState()
    fun clearWebStorage()
    fun reconfigureForAccount(suffix: String)
    fun reconfigureForAnonymous()
    fun loadIdentityFromAccount(account: Account)
    fun clearCurrentAuth()
    fun updateActivePassword(accountId: String, newPassword: String)
    suspend fun ensureCampusDetected() {}

    /** 在已切入的临时命名空间里验证，失败须抛出异常。 */
    suspend fun verifyAccount(account: Account): AccountVerification

    /** 重新添加失败时，保留之前删号时选择留下的缓存。 */
    suspend fun existingAccountData(accountId: String): Set<String>
    suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean, keep: Set<String>)

    /** 允许宿主在删除已落库后的清理期间阻止后台任务回写缓存。 */
    suspend fun withAccountRemoval(account: Account, deleteCache: Boolean, remove: suspend () -> Unit) = remove()

    fun onIdentityChanging(changing: Boolean) {}
    fun refreshNotifications() {}
    suspend fun onActivated(account: Account, added: Boolean) {}
    fun onAddFailure(error: Throwable) {}
}

/** 验证使用独立会话。事务落库后才切换当前身份并接管临时会话。 */
internal interface IsolatedAccountVerificationHost : AccountTransactionHost {
    fun adoptPreparedAccount()
    fun discardPreparedAccount()
}

/**
 * 一个进程内的账号操作共用同一实例。宿主若另有已提交身份的快照读取，应传入同一把 [lock]。
 * 调用者负责事务的生命周期。默认在调用者上下文执行，可指定新增和删除时的 [ioDispatcher]。
 */
class AccountTransactions(
    private val store: AccountStore,
    private val host: AccountTransactionHost,
    private val lock: Mutex = Mutex(),
    ioDispatcher: CoroutineDispatcher? = null,
) {
    private val io = ioDispatcher ?: EmptyCoroutineContext

    private inline fun <T> changingIdentity(changing: Boolean = true, block: () -> T): T {
        if (!changing) return block()
        host.onIdentityChanging(true)
        return try {
            block()
        } finally {
            host.onIdentityChanging(false)
        }
    }

    suspend fun switchTo(accountId: String): Account? = lock.withLock {
        changingIdentity {
            val account = store.get(accountId) ?: return@changingIdentity null
            switchToLocked(account, AccountContext.activeAccountId?.let(store::get))
        }
    }

    /** 恢复已提交的身份，不重写激活指针。 */
    internal suspend fun restoreActive() = lock.withLock {
        val account = store.activeAccount()
        val id = account?.accountId
        if (id == AccountContext.activeAccountId && id == host.loadedAccountId) return@withLock
        if (account == null) {
            clearCurrentIdentity()
        } else {
            enter(account)
        }
    }

    private suspend fun switchToLocked(account: Account, previous: Account?): Account {
        val accountId = account.accountId
        if (AccountContext.activeAccountId == accountId && host.loadedAccountId == accountId) {
            store.update(accountId) { it.copy(lastUsedAt = now()) }
            return account
        }
        try {
            enter(account)
            store.setActive(accountId)
            checkNotNull(store.update(accountId) { it.copy(lastUsedAt = now()) }) { SharedDataStrings.current.accountInvalidated }
        } catch (failure: Throwable) {
            rollback(previous, failure)
            throw failure
        }
        host.refreshNotifications()
        host.onActivated(account, added = false)
        return account
    }

    suspend fun addAccount(username: String, password: String, accountType: AccountType): Result<Account> {
        val user = username.trim()
        if (user.isEmpty() || password.isBlank()) {
            return Result.failure(IllegalArgumentException(SharedDataStrings.current.accountCredentialsRequired))
        }
        return lock.withLock {
            if (withContext(io) { store.get(user) } != null) {
                return@withLock Result.failure(IllegalArgumentException(SharedDataStrings.current.accountAlreadyExists))
            }
            changingIdentity {
                val result = AccountContext.verifying(user) {
                    withContext(io) { addLocked(Account(user, password, accountType, lastUsedAt = now())) }
                }
                result.exceptionOrNull()?.let(host::onAddFailure)
                result
            }
        }
    }

    private suspend fun addLocked(candidate: Account): Result<Account> {
        val previous = AccountContext.activeAccountId?.let(store::get)
        val id = candidate.accountId
        val isolated = host as? IsolatedAccountVerificationHost
        val retained = if (isolated == null) host.existingAccountData(id) else emptySet()
        var switching = isolated == null
        val verified = try {
            if (isolated == null) enter(candidate)
            val proof = host.verifyAccount(candidate)
            currentCoroutineContext().ensureActive()
            val account = candidate.verified(proof)
            saveActive(account, existing = null)
            if (isolated != null) {
                switching = true
                host.clearInMemorySessionState()
                host.clearWebStorage()
                isolated.adoptPreparedAccount()
                bind(account)
            }
            account
        } catch (failure: Throwable) {
            if (isolated != null) failure.recover { isolated.discardPreparedAccount() }
            if (switching) {
                rollback(previous, failure) {
                    if (isolated == null) host.wipeAccountFiles(id, cookiesOnly = false, keep = retained)
                }
            }
            if (failure is CancellationException || failure !is Exception ||
                (isolated != null && failure is SecureStoreUnavailable)
            ) {
                throw failure
            }
            return Result.failure(failure)
        }
        host.refreshNotifications()
        host.onActivated(verified, added = true)
        return Result.success(verified)
    }

    /**
     * 个人页首登在匿名会话中验证，成功后才发布清理屏障、写账号和迁移会话。
     * [verify] 负责准备临时凭据及探活；载入身份后由 [onCommitted] 在锁内捕获激活快照。
     */
    suspend fun <T> loginFromProfile(
        username: String,
        password: String,
        accountType: AccountType,
        verify: suspend () -> AccountVerification,
        adoptAnonymousSession: (String) -> Unit,
        discardPreparedCredentials: () -> Unit,
        onCommitted: (Account) -> T,
    ): T = lock.withLock {
        require(username.isNotBlank() && password.isNotBlank()) { SharedDataStrings.current.accountCredentialsRequired }
        val previous = AccountContext.activeAccountId
        check(previous == null || previous == username) { SharedDataStrings.current.accountSwitchedRetry }
        try {
            val proof = verify()
            currentCoroutineContext().ensureActive()
            val existing = store.get(username)
            val account = Account(
                username, password, accountType,
                nickname = existing?.nickname,
                fpVisitorId = existing?.fpVisitorId,
                rsaPublicKey = existing?.rsaPublicKey,
                lastUsedAt = now(),
            ).verified(proof)
            host.clearWebStorage()
            saveActive(account, existing)
            try {
                if (previous == null) adoptAnonymousSession(AccountContext.suffixFor(username))
                loadIdentity(account)
            } catch (failure: Throwable) {
                // 首登迁移失败只撤销激活，已通过验证的记录仍可重新选择。
                if (previous == null) rollback(null, failure)
                throw failure
            }
            onCommitted(account)
        } catch (failure: Throwable) {
            failure.recover { discardPreparedCredentials() }
            throw failure
        }
    }

    /** 更新存储、核对当前身份与解除密码熔断必须在同一把锁内完成。 */
    suspend fun updatePassword(accountId: String, newPassword: String) =
        updatePassword(accountId, newPassword) {}

    internal suspend fun updatePassword(accountId: String, newPassword: String, onSaved: () -> Unit) {
        lock.withLock {
            store.update(accountId) { it.copy(password = newPassword) } ?: return@withLock
            onSaved()
            if (AccountContext.activeAccountId == accountId) {
                host.updateActivePassword(accountId, newPassword)
            }
        }
    }

    suspend fun logoutCurrent() = lock.withLock {
        changingIdentity {
            if (AccountContext.activeAccountId == null) return@changingIdentity
            store.clearActive()
            clearCurrentIdentity()
            host.refreshNotifications()
        }
    }

    suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean = lock.withLock {
        val active = AccountContext.activeAccountId == accountId
        changingIdentity(active) {
            withContext(io) {
                val account = store.get(accountId) ?: return@withContext false
                try {
                    store.remove(accountId)
                } catch (failure: SecureStoreUnavailable) {
                    // 激活指针删除失败时，账号表可能已经写入。尽力恢复原记录。
                    failure.recover {
                        if (store.get(accountId) == null) store.upsert(account)
                    }
                    throw failure
                }
                try {
                    withContext(NonCancellable) {
                        host.withAccountRemoval(account, deleteCache) {
                            if (active) clearLiveSession()
                            host.wipeAccountFiles(accountId, cookiesOnly = !deleteCache, keep = emptySet())
                            if (active) {
                                val next = store.list().firstOrNull()
                                if (next == null) becomeAnonymous() else switchToLocked(next, previous = null)
                            }
                        }
                    }
                } catch (failure: Throwable) {
                    if (active && AccountContext.activeAccountId == accountId) {
                        // 删除已提交，后续清理失败也必须卸载已删除的身份。
                        failure.recover { becomeAnonymous() }
                    }
                    throw failure
                }
                true
            }
        }
    }

    private fun clearLiveSession() {
        // 清正在使用的会话，防止异步写盘把旧 cookie 写回。
        runCatching { host.clearCurrentAuth() }
        host.clearWebStorage()
    }

    private fun clearCurrentIdentity() {
        try {
            clearLiveSession()
        } finally {
            becomeAnonymous()
        }
    }

    private fun becomeAnonymous() {
        AccountContext.activeAccountId = null
        host.clearInMemorySessionState()
        host.reconfigureForAnonymous()
    }

    private suspend fun enter(account: Account) {
        host.clearInMemorySessionState()
        host.clearWebStorage()
        bind(account)
        detectCampus()
    }

    private fun bind(account: Account) {
        host.reconfigureForAccount(AccountContext.suffixFor(account.accountId))
        loadIdentity(account)
    }

    private fun loadIdentity(account: Account) {
        AccountContext.activeAccountId = account.accountId
        AccountContext.activeAccountType = account.accountType
        host.loadIdentityFromAccount(account)
    }

    private suspend fun detectCampus() {
        try {
            host.ensureCampusDetected()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 网络探测失败不影响切换，本次登录仍由实际验证决定。
        }
    }

    private fun Account.verified(proof: AccountVerification) = copy(
        nickname = proof.nickname ?: nickname,
        fpVisitorId = proof.fpVisitorId ?: fpVisitorId,
        rsaPublicKey = proof.rsaPublicKey ?: rsaPublicKey,
        rsaKeyTime = if (proof.rsaPublicKey != null) now() else 0L,
    )

    /** 账号表和激活指针是两个安全库键。第二笔失败时补偿第一笔，不在首笔被拒时删除原表条目。 */
    private fun saveActive(account: Account, existing: Account?) {
        try {
            store.upsert(account, setActive = true)
        } catch (failure: Throwable) {
            failure.recover {
                if (store.get(account.accountId) == account && existing != account) {
                    if (existing == null) store.remove(account.accountId) else store.upsert(existing)
                }
            }
            throw failure
        }
    }

    /** 回滚与本次新增产生的文件清理均不能被调用方取消，次生异常不能覆盖原始错误。 */
    private suspend fun rollback(previous: Account?, failure: Throwable, cleanup: suspend () -> Unit = {}) {
        withContext(NonCancellable) {
            failure.recover { host.clearInMemorySessionState() }
            failure.recover { host.clearWebStorage() }
            if (previous == null) {
                AccountContext.activeAccountId = null
                failure.recover { host.reconfigureForAnonymous() }
                failure.recover { store.clearActive() }
            } else {
                failure.recover { bind(previous) }
                failure.recover { store.setActive(previous.accountId) }
                failure.recover { detectCampus() }
            }
            failure.recover { cleanup() }
        }
    }

    private inline fun Throwable.recover(action: () -> Unit) {
        try {
            action()
        } catch (secondary: Throwable) {
            if (secondary !== this) addSuppressed(secondary)
        }
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()
}
