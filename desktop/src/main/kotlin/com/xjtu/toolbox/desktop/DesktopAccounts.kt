package com.xjtu.toolbox.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountCleanup
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.AccountsController
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.agent.AgentConfigStore
import com.xjtu.toolbox.agent.AgentMemory
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.platform.dataRootDir
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRoot
import java.io.File
import java.nio.file.Files
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.desktop.jiaocai1.DesktopJiaocai1ShelfStore
import com.xjtu.toolbox.desktop.media.DesktopDownloadTaskStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock

/** 多账号在桌面端的编排那一半 —— `:feature:account` 的 `AccountsController` 缝的实现。 */
internal class DesktopAccounts(
    private val auth: DesktopAuth,
    private val store: AccountStore = auth.accountStore,
) : AccountsController {

    /** 序列化切换 / 新增 / 删除。 */
    private val switchLock = auth.accountSwitchLock

    override fun accountList(): List<Account> = store.list()

    override suspend fun switchTo(accountId: String): Account? = switchLock.withLock {
        val account = store.get(accountId) ?: return@withLock null
        if (AccountContext.activeAccountId == accountId) {
            // 幂等：已是当前账号，只刷新 lastUsedAt（与 :app 的 switchToLocked 同一条）
            return@withLock store.update(accountId) { it.copy(lastUsedAt = nowMs()) } ?: account
        }
        auth.adoptAccount(account)
        store.setActive(accountId)
        store.update(accountId) { it.copy(lastUsedAt = nowMs()) } ?: account
    }

    override suspend fun addAccount(
        username: String,
        password: String,
        accountType: AccountType,
    ): Result<Account> = auth.accountTransactionScope.async {
        switchLock.withLock { addAccountLocked(username, password, accountType) }
    }.await()

    private suspend fun addAccountLocked(
        username: String,
        password: String,
        accountType: AccountType,
    ): Result<Account> {
        val user = username.trim()
        // 与 `:app` 的 `AccountManager.addAccountLocked` 同一判据：两个都按 `isBlank()`
        // （而不是 `isEmpty()`）—— 全是空格不算填了。
        if (user.isBlank() || password.isBlank()) {
            return Result.failure(IllegalArgumentException(DesktopStrings.current.accountEmptyCredentials))
        }
        if (store.get(user) != null) {
            return Result.failure(IllegalArgumentException(DesktopStrings.current.accountAlreadyExists))
        }

        auth.addingAccount = true
        try {
            return verifyAndSaveAccount(user, password, accountType).onFailure {
                // 验证期间账号页已卸载，失败改由窗口宿主提示。
                com.xjtu.toolbox.platform.showFailure(com.xjtu.toolbox.error.FriendlyError.of(it, DesktopStrings.current.actionAddAccount))
            }
        } finally {
            auth.addingAccount = false
        }
    }

    private suspend fun verifyAndSaveAccount(user: String, password: String, accountType: AccountType): Result<Account> {
        val previousActiveId = AccountContext.activeAccountId
        // 先切到新账号的命名空间做一次探活登录（此时还**没有**落库）
        val draft = Account(
            accountId = user,
            password = password,
            accountType = accountType,
            lastUsedAt = nowMs(),
        )
        val probe = runCatching {
            // 用户亲手填的密码：以前被拒过也放行一次去验，刚验过又被拒的不放行
            CasGate.confirmByUser(user, password)
            auth.adoptAccount(draft, publishLogin = false)
            auth.sessionManager.ensureSite(DesktopAuth.JWXT_SITE_KEY, userInitiated = true)
            auth.sessionManager.ensureSite(DesktopAuth.YWTB_SITE_KEY, userInitiated = true)
        }

        if (probe.isFailure) {
            val cause = probe.exceptionOrNull() ?: IllegalStateException(DesktopStrings.current.loginFailed)
            rollback(previousActiveId)
            runCatching { SessionBackend.wipe(AccountContext.suffixFor(user)) }
            if (cause is CancellationException) throw cause
            return Result.failure(cause)
        }

        val persisted = draft.copy(
            fpVisitorId = auth.sessionManager.fpVisitorId ?: draft.fpVisitorId,
            rsaPublicKey = auth.sessionManager.cachedRsaKey ?: draft.rsaPublicKey,
            rsaKeyTime = if (auth.sessionManager.cachedRsaKey != null) nowMs() else 0L,
            lastUsedAt = nowMs(),
        )
        try {
            store.upsert(persisted, setActive = true)
        } catch (e: Exception) {
            rollback(previousActiveId)
            runCatching { SessionBackend.wipe(AccountContext.suffixFor(user)) }
            if (e is CancellationException) throw e
            return Result.failure(e)
        }
        auth.publishAccountLogin()
        return Result.success(persisted)
    }

    override suspend fun updatePassword(accountId: String, newPassword: String) {
        // 与 `:app` 同一条约束：写存储、确认当前账号、写凭据要在切换锁里一次做完，
        // 否则切换插在中间会写出「旧账号密码 + 新账号」的错配。
        switchLock.withLock {
            store.update(accountId) { it.copy(password = newPassword) }
            if (AccountContext.activeAccountId == accountId) {
                // 用户亲手填的：哪怕和原来一样也解除密码熔断，让统一认证实际验一次
                auth.sessionManager.setCredentials(accountId, newPassword, userConfirmed = true)
            }
        }
    }

    override suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean = switchLock.withLock {
        if (store.get(accountId) == null) return@withLock false
        if (deleteCache) {
            com.xjtu.toolbox.notification.withExamReminderCacheCleared(accountId) { removeKnownAccount(accountId, true) }
        } else {
            removeKnownAccount(accountId, false)
        }
    }

    private suspend fun removeKnownAccount(accountId: String, deleteCache: Boolean): Boolean {
        if (deleteCache) {
            InboxStore.clearAccount(accountId)
            val quarantined = File(keyValueStoreRoot(), "${InboxStore.accountStoreName(accountId)}.properties.corrupt")
            Files.deleteIfExists(quarantined.toPath())
        }
        // 当前账号要先把正在用的会话放掉，否则 debounce 写盘会把 TGC 写回刚清掉的文件
        if (AccountContext.activeAccountId == accountId) {
            auth.sessionManager.clearCredentials()
            auth.sessionManager.forgetAllSites()
        }
        SessionBackend.wipe(AccountContext.suffixFor(accountId))
        if (deleteCache) {
            try {
                wipeDesktopCaches(accountId)
            } catch (e: Throwable) {
                // 没删成（没清干净或中途取消），账号还留着：上面放掉的会话接回来
                if (AccountContext.activeAccountId == accountId) store.get(accountId)?.let(auth::adoptAccount)
                throw e
            }
        }

        store.remove(accountId)

        if (AccountContext.activeAccountId == accountId) {
            val remaining = store.list()
            val next = remaining.firstOrNull()
            if (next != null) {
                auth.adoptAccount(next)
                store.setActive(next.accountId)
            } else {
                auth.dropToAnonymous()
                store.clearActive()
            }
        }
        return true
    }

    /** 新增失败后回到原账号；没有原账号（或它已经不在了）就回匿名。 */
    private fun rollback(previousActiveId: String?) {
        val previous = previousActiveId?.let { store.get(it) }
        if (previous != null) {
            auth.adoptAccount(previous)
            store.setActive(previous.accountId)
        } else {
            auth.dropToAnonymous()
        }
    }

    /** 删掉这个账号在本端的本地缓存（`deleteCache = true` 那一档）。 */
    private suspend fun wipeDesktopCaches(accountId: String) {
        DesktopHomeSignals.filledAccounts -= accountId
        val cleanup = AccountCleanup()
        // 放在最前面：后面任何一步没删成，也不会把这个账号的内容从云端一起删掉
        cleanup.step { com.xjtu.toolbox.desktop.archive.DesktopArchiveHost.forgetSyncBaseline() }
        // 旧版成绩报表页留下的缓存（页面已并入成绩查询），删账号时一并清掉
        cleanup.step { keyValueStore(accountScopedStoreName(LEGACY_SCORE_REPORT_STORE, accountId)).clear() }
        // 下载队列、教材书架、课表族缓存（课表、考试、成绩、学堂列表等，见 desktopAccountCache）
        for (name in listOf(DesktopDownloadTaskStore.STORE_NAME, DesktopJiaocai1ShelfStore.STORE_NAME, DesktopScheduleHost.SCHEDULE_CACHE_STORE)) {
            cleanup.step { secureKeyValueStore(accountScopedStoreName(name, accountId)).clear() }
        }
        cleanup.step { com.xjtu.toolbox.venue.VenueOrderCache.invalidate(accountId) }
        val suffix = AccountContext.suffixFor(accountId)
        // 校园卡流水、待办、小岱的任务与分享、考勤记录等：各端共用同一份名单
        cleanup.step {
            AccountPreferences.clearSavedData(accountId, savedIds = runCatching { store.list().map { it.accountId } }.getOrNull())
        }
        cleanup.step { AccountPreferences.clearSharedKeys(accountId) }
        cleanup.step { LibraryLog.clearAccount(accountId) }
        // 小岱的设置（含 API Key）、记忆，付款码勾选
        for (name in listOf(AgentConfigStore.STORE, AgentConfigStore.STORE_SECURE, AgentMemory.STORE, "payment_code")) {
            cleanup.step { secureKeyValueStore(name + suffix).clear() }
        }
        // 对话、附件图、手账
        for (dir in listOf(File(dataRootDir(), "agent_sessions$suffix"), DesktopAgentImages.dir(suffix), File(dataRootDir(), "term_reports$suffix"))) {
            cleanup.step { check(dir.deleteRecursively()) { DesktopStrings.current.cleanupDeleteFailed(dir.name) } }
        }
        cleanup.step {
            KeyValueCustomCourseStore(secureKeyValueStore(DesktopScheduleHost.CUSTOM_COURSE_STORE)).deleteByAccount(accountId)
        }
        cleanup.finish()
    }

    private fun nowMs(): Long = System.currentTimeMillis()

    internal companion object {
        const val LEGACY_SCORE_REPORT_STORE = "score_report"
    }
}

/** 外壳每次组合建一个（与 `DesktopAuth` 同生命周期）：它只持有 `auth` 与那份账号表，自身没有状态。 */
@Composable
internal fun rememberDesktopAccounts(auth: DesktopAuth): DesktopAccounts =
    remember(auth) { DesktopAccounts(auth) }
