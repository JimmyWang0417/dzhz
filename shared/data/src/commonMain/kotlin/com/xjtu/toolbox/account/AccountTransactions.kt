package com.xjtu.toolbox.account

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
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

/** 在单独一份会话里验证账号，正在用的账号不受影响；通过后这份会话直接接着用。 */
interface AccountVerifier {
    /** 失败须抛出异常。[withYwtb]：教务登上后顺带登好一网通办，见 [com.xjtu.toolbox.auth.warmUpYwtb]。 */
    suspend fun verify(account: Account, withYwtb: Boolean): AccountVerification

    /** 账号已存好：把验证用的会话接过来，当作 [account] 的会话。 */
    fun adopt(account: Account)

    /** 验证用的会话不要了。没有或已经接走时什么都不做。 */
    fun discard()
}

/**
 * 由宿主实现会话、网页存储和本地文件操作。回调在事务锁内执行，不能重入账号事务。
 * [reconfigureForAccount] 和 [reconfigureForAnonymous] 负责换绑会话并推进账号代数。
 */
interface AccountTransactionHost {
    val loadedAccountId: String?
    fun clearInMemorySessionState()

    /** [ownerChanged]：真的换了人。首次登录和同一账号重新登录不算。 */
    fun clearWebStorage(ownerChanged: Boolean)
    fun reconfigureForAccount(suffix: String)
    fun reconfigureForAnonymous()
    fun loadIdentityFromAccount(account: Account)
    fun clearCurrentAuth()
    fun updateActivePassword(accountId: String, newPassword: String)
    suspend fun ensureCampusDetected() {}

    /**
     * 要验证另一个账号了：当前账号正在跑的站点登录先停下。它们可能弹短信验证，和新账号的排在一起，
     * 用户分不清哪个验证码该填给谁。
     */
    fun cancelPendingLogins() {}

    /** 清掉某账号的登录状态；[cookiesOnly] 为假时连本地数据一起清。没清干净须抛出异常。 */
    suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean)

    /** 允许宿主在清理期间阻止后台任务回写缓存。 */
    suspend fun withAccountRemoval(account: Account, deleteCache: Boolean, remove: suspend () -> Unit) = remove()

    fun onIdentityChanging(changing: Boolean) {}
    fun refreshNotifications() {}
    suspend fun onActivated(account: Account, added: Boolean) {}
    suspend fun onRemoved(account: Account, deleteCache: Boolean) {}

    /** 换身份期间账号页可能已经卸载，失败由宿主提示。 */
    fun onAddFailure(error: Throwable) {}
    fun onRemoveFailure(error: Throwable) {}
}

/** 重启后恢复哪个账号记在哪里。 */
interface ActiveAccountPointer {
    fun set(account: Account)
    fun clear()
}

private class StoredPointer(private val store: AccountStore) : ActiveAccountPointer {
    override fun set(account: Account) = store.setActive(account.accountId)
    override fun clear() = store.clearActive()
}

/**
 * 切换、添加、登录、退出、删除账号的步骤，各端共用一份。
 *
 * 一个进程内的账号操作共用同一实例。宿主若另有已提交身份的快照读取，应传入同一把 [lock]。
 * 账号页会随账号重建，事务和清理不能跟着页面取消时传入 [scope]，由它持有；默认在调用者上下文执行。
 * 新增、登录和删除要读写加密存储，可指定 [ioDispatcher]。
 *
 * @param switchToRemaining 删掉当前账号后接着用剩下的账号；为假时回到未登录。
 */
class AccountTransactions(
    private val store: AccountStore,
    private val host: AccountTransactionHost,
    private val verifier: AccountVerifier,
    private val lock: Mutex = Mutex(),
    private val scope: CoroutineScope? = null,
    ioDispatcher: CoroutineDispatcher? = null,
    private val pointer: ActiveAccountPointer = StoredPointer(store),
    private val switchToRemaining: Boolean = true,
) {
    private val io = ioDispatcher ?: EmptyCoroutineContext

    private suspend fun <T> owned(block: suspend () -> T): T =
        if (scope == null) block() else scope.async { block() }.await()

    private inline fun <T> changingIdentity(changing: Boolean = true, block: () -> T): T {
        if (!changing) return block()
        host.onIdentityChanging(true)
        return try {
            block()
        } finally {
            host.onIdentityChanging(false)
        }
    }

    suspend fun switchTo(accountId: String): Account? = owned {
        lock.withLock {
            val account = store.get(accountId) ?: return@withLock null
            if (AccountContext.activeAccountId == accountId && host.loadedAccountId == accountId) {
                return@withLock store.update(accountId) { it.copy(lastUsedAt = now()) } ?: account
            }
            changingIdentity { switchToLocked(account, AccountContext.activeAccountId?.let(store::get)) }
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
        val switched = try {
            enter(account)
            pointer.set(account)
            checkNotNull(store.update(account.accountId) { it.copy(lastUsedAt = now()) }) {
                SharedDataStrings.current.accountInvalidated
            }
        } catch (failure: Throwable) {
            rollback(previous, failure)
            throw failure
        }
        host.refreshNotifications()
        host.onActivated(switched, added = false)
        return switched
    }

    /** 添加一个还没存过的账号。验证没通过时原账号照常使用，什么都没变。 */
    suspend fun addAccount(username: String, password: String, accountType: AccountType): Result<Account> {
        val user = username.trim()
        if (user.isEmpty() || password.isBlank()) {
            return Result.failure(IllegalArgumentException(SharedDataStrings.current.accountCredentialsRequired))
        }
        return owned {
            lock.withLock {
                if (withContext(io) { store.get(user) } != null) {
                    return@withLock Result.failure(IllegalArgumentException(SharedDataStrings.current.accountAlreadyExists))
                }
                changingIdentity {
                    try {
                        val candidate = Account(user, password, accountType, lastUsedAt = now())
                        val account = withContext(io) { verifyAndEnter(candidate, existing = null, withYwtb = true) }
                        host.onActivated(account, added = true)
                        Result.success(account)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        host.onAddFailure(failure)
                        Result.failure(failure)
                    }
                }
            }
        }
    }

    /**
     * 在登录页登录。账号可以已经存过（退出后再登、重新登录），昵称和设备指纹沿用存着的。
     * [onCommitted] 在锁内执行，用来取本次激活的快照。
     */
    suspend fun <T> login(account: Account, onCommitted: (Account) -> T): T = lock.withLock {
        val id = account.accountId.trim()
        require(id.isNotEmpty() && account.password.isNotBlank()) { SharedDataStrings.current.accountCredentialsRequired }
        val previous = AccountContext.activeAccountId
        check(previous == null || previous == id) { SharedDataStrings.current.accountSwitchedRetry }
        withContext(io) {
            val existing = store.get(id)
            val candidate = account.copy(
                accountId = id,
                nickname = existing?.nickname ?: account.nickname,
                fpVisitorId = existing?.fpVisitorId ?: account.fpVisitorId,
                rsaPublicKey = existing?.rsaPublicKey ?: account.rsaPublicKey,
                rsaKeyTime = if (existing?.rsaPublicKey != null) existing.rsaKeyTime else account.rsaKeyTime,
                lastUsedAt = now(),
            )
            onCommitted(verifyAndEnter(candidate, existing, withYwtb = false))
        }
    }

    /** 先在单独一份会话里验证，通过后才存账号、换身份。 */
    private suspend fun verifyAndEnter(candidate: Account, existing: Account?, withYwtb: Boolean): Account {
        val previousId = AccountContext.activeAccountId
        val ownerChanged = previousId != null && previousId != candidate.accountId
        try {
            if (ownerChanged) host.cancelPendingLogins()
            detectCampus()
            // 用户亲手填的密码：以前被拒过也放行一次去验，刚验过又被拒的不放行
            CasGate.confirmByUser(candidate.accountId, candidate.password)
            val account = candidate.verified(verifier.verify(candidate, withYwtb))
            currentCoroutineContext().ensureActive()
            // 先发布网页存储的清理屏障再存账号：中途被杀，重启后新账号也不会读到上一个人的网页数据
            host.clearWebStorage(ownerChanged)
            saveActive(account, existing)
            try {
                if (ownerChanged) host.clearInMemorySessionState()
                verifier.adopt(account)
                loadIdentity(account)
            } catch (failure: Throwable) {
                // 接管会话失败只撤销激活，已通过验证的账号仍可重新选择
                rollback(previousId?.let(store::get), failure)
                throw failure
            }
            host.refreshNotifications()
            if (ownerChanged) detectCampus() // 清内存状态时把探测结果也清了
            return account
        } catch (failure: Throwable) {
            failure.recover { verifier.discard() }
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

    suspend fun logoutCurrent() = owned {
        lock.withLock {
            if (AccountContext.activeAccountId == null) return@withLock
            changingIdentity {
                pointer.clear()
                clearCurrentIdentity()
                host.refreshNotifications()
            }
        }
    }

    /**
     * 删除账号。先清数据再删账号表里的记录：没清干净时账号还在，会话接回来，可以再删一次。
     * [deleteCache] 为假时只清登录状态，本地数据留着，重新添加后接着用。
     */
    suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean = owned {
        lock.withLock {
            val active = AccountContext.activeAccountId == accountId
            changingIdentity(active) {
                try {
                    // 一旦开始清理就做完，不能停在半路
                    withContext(io + NonCancellable) { removeLocked(accountId, active, deleteCache) }
                } catch (failure: Exception) {
                    if (active) host.onRemoveFailure(failure)
                    throw failure
                }
            }
        }
    }

    private suspend fun removeLocked(accountId: String, active: Boolean, deleteCache: Boolean): Boolean {
        val account = store.get(accountId) ?: return false
        host.withAccountRemoval(account, deleteCache) {
            try {
                if (active) {
                    pointer.clear() // 最先撤：中途被杀，重启后也不会又恢复成清了一半的账号
                    // 先离开这个账号再清：正在用的会话不关掉，会把旧 cookie 写回刚清掉的文件
                    clearCurrentIdentity()
                }
                host.wipeAccountFiles(accountId, cookiesOnly = !deleteCache)
                removeRow(account)
            } catch (failure: Throwable) {
                if (active) {
                    failure.recover { enter(account) }
                    failure.recover { pointer.set(account) }
                }
                throw failure
            }
        }
        if (active) {
            val next = if (switchToRemaining) store.list().firstOrNull() else null
            if (next != null) {
                switchToLocked(next, previous = null)
            } else {
                host.refreshNotifications()
            }
        }
        host.onRemoved(account, deleteCache)
        return true
    }

    private fun removeRow(account: Account) {
        try {
            store.remove(account.accountId)
        } catch (failure: SecureStoreUnavailable) {
            // 激活指针删除失败时，账号表可能已经写入。尽力恢复原记录。
            failure.recover {
                if (store.get(account.accountId) == null) store.upsert(account)
            }
            throw failure
        }
    }

    private fun clearLiveSession() {
        // 清正在使用的会话，防止异步写盘把旧 cookie 写回。
        runCatching { host.clearCurrentAuth() }
        host.clearWebStorage(ownerChanged = true)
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
        host.clearWebStorage(ownerChanged = true)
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
        rsaKeyTime = if (proof.rsaPublicKey == null || reusesKey(proof)) rsaKeyTime else now(),
    )

    /** 用的还是存着的那把公钥，没有重新取过：有效期不能跟着往后推。 */
    private fun Account.reusesKey(proof: AccountVerification) =
        proof.rsaPublicKey == rsaPublicKey && freshRsaPublicKey(now()) != null

    /** 账号表和激活指针是两个安全库键。第二笔失败时补偿第一笔，不在首笔被拒时删除原表条目。 */
    private fun saveActive(account: Account, existing: Account?) {
        try {
            store.upsert(account)
            pointer.set(account)
        } catch (failure: Throwable) {
            failure.recover {
                if (store.get(account.accountId) == account && existing != account) {
                    if (existing == null) store.remove(account.accountId) else store.upsert(existing)
                }
            }
            throw failure
        }
    }

    /** 回滚不能被调用方取消，次生异常不能覆盖原始错误。 */
    private suspend fun rollback(previous: Account?, failure: Throwable) {
        withContext(NonCancellable) {
            failure.recover { host.clearInMemorySessionState() }
            failure.recover { host.clearWebStorage(ownerChanged = true) }
            if (previous == null) {
                AccountContext.activeAccountId = null
                failure.recover { host.reconfigureForAnonymous() }
                failure.recover { pointer.clear() }
            } else {
                failure.recover { bind(previous) }
                failure.recover { pointer.set(previous) }
                failure.recover { detectCampus() }
            }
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
