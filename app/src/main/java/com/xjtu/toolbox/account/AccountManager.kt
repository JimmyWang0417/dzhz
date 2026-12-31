package com.xjtu.toolbox.account

import android.content.Context
import android.util.Log
import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.data.SecurePrefs
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.recordPreferenceNames
import com.xjtu.toolbox.data.recordPreferences
import com.xjtu.toolbox.data.sessionIndexDirectories
import com.xjtu.toolbox.data.writeSessionIndex
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.schedule.CalendarSyncIds
import com.xjtu.toolbox.util.redactUrl
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 多账号编排器。统一处理切换、新增、删除、登出。
 *
 * 持有 [SessionManager] 与 [AppLoginStateHolder] 的引用，切换账号时：
 *  1. 清空旧账号内存会话状态（[AppLoginStateHolder.clearInMemorySessionState]）
 *  2. 用目标账号命名空间重建 SessionManager backends（[SessionManager.reconfigureForAccount]）
 *  3. 从 [AccountStore] 载入目标账号身份到内存（[AppLoginStateHolder.loadIdentityFromAccount]）
 *  4. 更新 [AccountContext.activeAccountId]、AccountStore.lastUsedAt
 *  5. 触发懒加载热加载（由 UI 层观察 [AppLoginStateHolder.accountId] 变化驱动）
 *
 * 「切换模式」：同一时刻仅一个账号在线，其余账号的 cookies/缓存静默躺在磁盘命名空间里，
 * 切回时由步骤 2 的 cookieJar 实例化直接复用，无需重新登录（除非服务端 session 已过期）。
 *
 * 实现 `:feature:account` 的 `AccountsController`：动作本体要宿主能力（`Context` 清 SharedPreferences / Room /
 * 头像 / agent 配置、WebView 存储、`AppLoginStateHolder`），所以留在 `:app`。
 */
class AccountManager(
    private val context: Context,
    private val accountStore: AccountStore,
    private val webStorageCleanup: (Context) -> Unit = {
        com.xjtu.toolbox.util.WebViewAccountStorage.clear(it)
    },
    private val refreshNotifications: (Context) -> Unit = ::refreshAccountReminders,
    private val markAccountSwitched: (Context) -> Unit = {
        com.xjtu.toolbox.util.WebViewAccountStorage.markAccountTransition(it)
    },
) : AccountsController {

    lateinit var sessionManager: SessionManager
        internal set
    lateinit var holder: AppLoginStateHolder
        internal set

    /** 序列化所有账号切换/新增/删除/登出操作，避免并发导致命名空间与 AccountContext 错位。 */
    private val switchLock = Mutex()

    private val transactionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal var identityChanging by mutableStateOf(false)
        private set
    internal var reopenAccountsAfterFailedAdd by mutableStateOf(false)
        private set

    internal fun consumeReopenAccountsAfterFailedAdd(): Boolean {
        if (!reopenAccountsAfterFailedAdd) return false
        reopenAccountsAfterFailedAdd = false
        return true
    }

    // 账号页随会话重建，事务及清理必须由进程级账号管理器持有。
    private suspend fun <T> changeIdentity(
        changesActiveIdentity: () -> Boolean = { true },
        block: suspend () -> T,
    ): T = transactionScope.async {
        switchLock.withLock {
            val previousOwner = AccountContext.activeAccountId
            val changing = changesActiveIdentity()
            identityChanging = changing
            try {
                block()
            } finally {
                if (previousOwner != AccountContext.activeAccountId) {
                    runCatching { com.xjtu.toolbox.notification.ReminderNotifier.cancelScheduleChange(context) }
                }
                identityChanging = false
                // 切号、登出、删号后桌面小组件立刻换成新账号的（或清空），不等下一次定时刷新
                // 待办、校园卡按当前账号后缀读缓存，同样要重画；各自 runCatching，一个失败不拦其他
                if (changing) {
                    runCatching { com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context) }
                    runCatching { com.xjtu.toolbox.widget.TodoWidgetUpdater.requestUpdate(context) }
                    // 智能卡片已由课表那次带着重画
                    runCatching {
                        com.xjtu.toolbox.widget.CampusCardWidgetUpdater.requestUpdate(context, refreshSmartWidget = false)
                    }
                }
            }
        }
    }.await()

    /** 短暂锁定已提交的账号快照，遇到切号或新增账号验证则跳过本次读取。 */
    internal fun <T> withCommittedAccount(block: (Account, AccountActivation) -> T): T? {
        if (!switchLock.tryLock()) return null
        try {
            return committedAccountLocked(block)
        } finally {
            switchLock.unlock()
        }
    }

    private fun <T> committedAccountLocked(block: (Account, AccountActivation) -> T): T? {
        val account = accountStore.activeAccount() ?: return null
        if (account.accountId != AccountContext.activeAccountId || account.accountId != holder.accountId ||
            account.accountId != sessionManager.credentials?.first
        ) return null
        return block(account, AccountActivation(account.accountId, AccountContext.switchEpoch))
    }

    internal suspend fun captureActivation(): AccountActivation? = switchLock.withLock {
        committedAccountLocked { _, activation -> activation }
    }

    internal suspend fun <T> withActivation(expected: AccountActivation, block: () -> T): T? = switchLock.withLock {
        committedAccountLocked { _, actual -> if (expected.matches(actual)) block() else null }
    }

    internal suspend fun isCurrentActivation(expected: AccountActivation): Boolean =
        withActivation(expected) { true } == true

    override fun accountList(): List<Account> = accountStore.list()
    fun activeAccount(): Account? = accountStore.activeAccount()
    fun accountCount(): Int = accountStore.list().size

    /**
     * 清空 WebView 的 cookie 和 localStorage / IndexedDB，并作废一网通办令牌。内置浏览器会把 CAS 的 TGC
     * 同步进 WebView，不清的话换了账号打开内置浏览器还是上一个人。
     * 清理标记失败由 WebView 屏障保留，不能中断原生身份切换或回滚。
     */
    private fun clearWebViewStorage(crossAccount: Boolean = true) {
        com.xjtu.toolbox.auth.CampusProbe.ywtbToken = null
        if (crossAccount) markAccountSwitched(context)
        webStorageCleanup(context)
    }

    /**
     * 切换到目标账号。幂等：若已是当前账号则仅更新 lastUsedAt。
     * @return 切换后的 [Account]；目标不存在则返回 null。
     */
    override suspend fun switchTo(accountId: String): Account? = changeIdentity {
        switchToLocked(accountId)
    }

    private suspend fun switchToLocked(accountId: String): Account? {
        val account = accountStore.get(accountId) ?: run {
            Log.w(TAG, "switchTo: account ${accountId.redactUrl()} not found")
            return null
        }
        if (AccountContext.activeAccountId == accountId && holder.accountId == accountId) {
            // 已是当前账号：仅刷新 lastUsedAt
            accountStore.update(accountId) { it.copy(lastUsedAt = System.currentTimeMillis()) }
            return account
        }

        Log.i(TAG, "Switching account: ${AccountContext.activeAccountId.redactUrl()} -> ${accountId.redactUrl()}")
        // 1) 清旧账号内存态
        holder.clearInMemorySessionState()
        // 1.5) 清 WebView 本地存储：不少校内页面把令牌存在 localStorage（cookie 清不掉），
        // WebVPN 下各站点还共用同一个 origin，不清会让新账号捡到上一个账号仍有效的令牌。
        clearWebViewStorage()
        // 2) 重建 SessionManager backends（旧 cookieJar 磁盘保留以便切回）
        sessionManager.reconfigureForAccount(AccountContext.suffixFor(accountId))
        // 3) 载入新账号身份（内部会设置 AccountContext.activeAccountId）
        holder.loadIdentityFromAccount(account)
        runCatching { holder.ensureCampusDetected() }
            .onFailure { Log.w(TAG, "switchTo campus detect failed: ${it.message}") }
        // 4) 持久化激活指针 + lastUsedAt
        accountStore.setActive(accountId)
        accountStore.update(accountId) { it.copy(lastUsedAt = System.currentTimeMillis()) }
        refreshNotifications(context)
        // 5) 通知 UI：避免在「我的」页面改信息时误以为是当前账号。
        // 显式切到 Main 线程：mutableStateOf 的写入对其他线程不可见，必须在主线程上 set。
        withContext(Dispatchers.Main) {
            holder.switchNotice = AppStrings.current.accountSwitchedTo(account.nickname ?: account.accountId)
        }
        return account
    }

    /**
     * 新增账号：先切换到新账号命名空间做一次 JWXT 探活登录，成功后落库。
     *
     * @return Result：成功返回新增的 [Account]；失败返回错误信息。
     * 失败时自动切回原激活账号，不留中间态。
     */
    override suspend fun addAccount(
        username: String,
        password: String,
        accountType: AccountType,
    ): Result<Account> {
        if (username.isBlank() || password.isBlank()) {
            return Result.failure(IllegalArgumentException(AppStrings.current.accountEmptyCredentials))
        }
        if (withContext(Dispatchers.IO) { accountStore.get(username) } != null) {
            return Result.failure(IllegalArgumentException(AppStrings.current.accountAlreadyExists))
        }
        return changeIdentity {
            val result = AccountContext.verifying(username.trim()) {
                withContext(Dispatchers.IO) { addAccountLocked(username, password, accountType) }
            }
            // 原发起页已卸载，失败结果由宿主显示，并提示外壳回到账号管理页。
            result.exceptionOrNull()?.let {
                reopenAccountsAfterFailedAdd = true
                com.xjtu.toolbox.platform.showFailure(com.xjtu.toolbox.error.FriendlyError.of(it, AppStrings.current.accountAddAction))
            }
            result
        }
    }

    private suspend fun addAccountLocked(
        username: String,
        password: String,
        accountType: AccountType,
    ): Result<Account> {
        // 与桌面、serve 同一口径：学号两端的空白不算数（否则带空格的学号会被当成另一个账号）
        val user = username.trim()
        if (user.isBlank() || password.isBlank()) {
            return Result.failure(IllegalArgumentException(AppStrings.current.accountEmptyCredentials))
        }
        if (accountStore.get(user) != null) {
            return Result.failure(IllegalArgumentException(AppStrings.current.accountAlreadyExists))
        }

        val previousActiveId = AccountContext.activeAccountId
        // 删号时可选保留缓存；重新添加失败只清这次新产生的，不能把保留下来的对话、自定义课程一起删掉
        val retained = existingAccountData(user)
        // 构造临时 Account 用于载入身份（尚未落库）
        val tempAccount = Account(
            accountId = user,
            password = password,
            accountType = accountType,
            lastUsedAt = System.currentTimeMillis(),
        )

        // 切到新账号命名空间
        holder.clearInMemorySessionState()
        // 新增账号同样是身份切换：先发布清理屏障，避免新账号页面读到上一账号的 WebView 数据。
        clearWebViewStorage(crossAccount = previousActiveId != null)
        sessionManager.reconfigureForAccount(AccountContext.suffixFor(user))
        // 用户亲手填的密码：以前被拒过也放行一次去验，刚验过又被拒的不放行
        com.xjtu.toolbox.auth.CasGate.confirmByUser(user, password)
        holder.loadIdentityFromAccount(tempAccount)
        runCatching { holder.ensureCampusDetected() }
            .onFailure { Log.w(TAG, "addAccount campus detect failed: ${it.message}") }

        // 探活：教务登录作为账号凭据校验；一网通办作为预热（非凭据类站点异常不阻断添加，与 loginFromProfile 一致）。
        val loginResult = runCatching {
            sessionManager.ensureSite(com.xjtu.toolbox.auth.LoginType.JWXT, userInitiated = true)
            warmUpYwtbForAdd()
        }

        if (loginResult.isFailure) {
            // 回滚到原账号
            val cause = loginResult.exceptionOrNull() ?: IllegalStateException(AppStrings.current.accountLoginFailed)
            Log.w(TAG, "addAccount login failed: ${cause.message}")
            withContext(NonCancellable) {
                rollbackTo(previousActiveId)
                runCatching { wipeAccountFiles(user, cookiesOnly = false, keep = retained) }
                    .exceptionOrNull()?.let(cause::addSuppressed)
            }
            if (cause is CancellationException) throw cause
            return Result.failure(cause)
        }

        // 登录成功：捕获 nickname / fpVisitorId / rsaKey 后落库
        val nickname = holder.ywtbUserInfo?.userName
        val persisted = tempAccount.copy(
            nickname = nickname,
            fpVisitorId = sessionManager.fpVisitorId ?: tempAccount.fpVisitorId,
            rsaPublicKey = sessionManager.cachedRsaKey ?: tempAccount.rsaPublicKey,
            rsaKeyTime = if (sessionManager.cachedRsaKey != null) System.currentTimeMillis() else 0L,
        )
        try {
            accountStore.upsert(persisted, setActive = true)
        } catch (e: Exception) {
            withContext(NonCancellable) {
                runCatching { accountStore.remove(user) }.exceptionOrNull()?.let(e::addSuppressed)
                rollbackTo(previousActiveId)
                runCatching { wipeAccountFiles(user, cookiesOnly = false, keep = retained) }
                    .exceptionOrNull()?.let(e::addSuppressed)
            }
            if (e is CancellationException) throw e
            return Result.failure(e)
        }
        refreshNotifications(context)
        Log.i(TAG, "addAccount ok: $user")
        withContext(Dispatchers.Main) {
            holder.switchNotice = AppStrings.current.accountAddedAndSwitched(nickname ?: user)
        }
        return Result.success(persisted)
    }

    /** 一网通办预热：凭据被拒、取消或切号仍阻断添加，其余站点异常仅记录日志不回滚已验证的账号。 */
    private suspend fun warmUpYwtbForAdd() {
        try {
            sessionManager.ensureSite(com.xjtu.toolbox.auth.LoginType.YWTB, userInitiated = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: com.xjtu.toolbox.auth.PasswordInvalidatedException) {
            throw e
        } catch (e: com.xjtu.toolbox.auth.MfaCancelledException) {
            throw e
        } catch (e: com.xjtu.toolbox.auth.AccountSwitchedException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "addAccount YWTB warm-up failed, continuing with JWXT: ${e.message}")
        }
    }

    /**
     * 更新账号密码（用户在设置页改密后调用）。同步清除密码失效熔断。
     */
    override suspend fun updatePassword(accountId: String, newPassword: String) {
        // 写存储、「确认当前账号」与「写入凭据」必须在账号切换锁内原子完成（CodeRabbit 六轮）：
        // 切换若插在中间，会写出「旧账号密码 + 新账号代数」的错配快照；等锁时被取消则两边都保持旧密码。
        switchLock.withLock {
            accountStore.update(accountId) { it.copy(password = newPassword) }
            if (AccountContext.activeAccountId == accountId) {
                holder.savedPassword = newPassword
                // 用户亲手填的：哪怕和原来一样也解除密码熔断，让统一认证实际验一次
                sessionManager.setCredentials(accountId, newPassword, userConfirmed = true)
            }
        }
    }

    /**
     * 更新当前账号昵称（YWTB 拉取到全名后缓存）。
     */
    fun updateNickname(accountId: String, nickname: String?) {
        if (nickname.isNullOrBlank()) return
        accountStore.update(accountId) { it.copy(nickname = nickname) }
    }

    /** 首登验证、账号落库和会话换绑共用账号切换锁。 */
    internal suspend fun loginFromProfile(
        state: AppLoginState,
        username: String,
        password: String,
    ) = withContext(Dispatchers.IO) {
        switchLock.withLock {
            val previous = AccountContext.activeAccountId
            check(previous == null || previous == username) { AppStrings.current.accountSwitchedRetry }
            try {
                state.prepareCredentialsForLogin(username, password)
                state.ensureCampusDetected()
                sessionManager.purgeAnonymousSession()
                sessionManager.ensureSite(com.xjtu.toolbox.auth.LoginType.JWXT, userInitiated = true)
                val existing = accountStore.get(username)
                val account = Account(
                    accountId = username,
                    password = password,
                    accountType = state.accountType,
                    nickname = existing?.nickname,
                    fpVisitorId = sessionManager.fpVisitorId ?: existing?.fpVisitorId,
                    rsaPublicKey = sessionManager.cachedRsaKey ?: existing?.rsaPublicKey,
                    rsaKeyTime = if (sessionManager.cachedRsaKey != null) System.currentTimeMillis() else 0L,
                    lastUsedAt = System.currentTimeMillis(),
                )
                // First-login persistence also changes the active identity; publish the same barrier as other transitions.
                clearWebViewStorage(crossAccount = previous != null && previous != username)
                accountStore.upsert(account, setActive = true)
                if (previous == null) {
                    try {
                        sessionManager.adoptAnonymousSession(AccountContext.suffixFor(username))
                    } catch (e: Exception) {
                        runCatching { sessionManager.reconfigureForAnonymous() }.exceptionOrNull()?.let(e::addSuppressed)
                        runCatching { accountStore.clearActive() }.exceptionOrNull()?.let(e::addSuppressed)
                        throw e
                    }
                }
                state.loadIdentityFromAccount(account)
                state.finishPreparedLogin()
                committedAccountLocked { _, activation -> activation }
            } catch (e: Exception) {
                state.discardPreparedCredentials()
                throw e
            }
        }
    }

    /**
     * 删除账号：清除凭据及缓存；未核对的体育办理保护单独保留，重新添加同一账号仍生效。
     * @param deleteCache true=同时删除本地缓存（课表/成绩/对话）；false=仅删凭据与 cookies。
     */
    override suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean = changeIdentity(
        changesActiveIdentity = { AccountContext.activeAccountId == accountId },
    ) {
        withContext(Dispatchers.IO) { removeAccountLocked(accountId, deleteCache) }
    }

    private suspend fun removeAccountLocked(accountId: String, deleteCache: Boolean): Boolean {
        val account = accountStore.get(accountId) ?: return false
        return if (deleteCache) {
            com.xjtu.toolbox.notification.withExamReminderCacheCleared(accountId) { removeKnownAccount(account, true) }
        } else {
            removeKnownAccount(account, false)
        }
    }

    private suspend fun removeKnownAccount(account: Account, deleteCache: Boolean): Boolean {
        val accountId = account.accountId
        if (deleteCache) com.xjtu.toolbox.inbox.InboxStore.clearAccount(accountId)
        val retainedSportsWrite = deleteCache &&
            com.xjtu.toolbox.sports.SportsWriteStore.forAccount(context, accountId).read() != null

        // 当前账号要清正在用的 jar，否则 debounce 写盘会把 TGC 写回
        if (AccountContext.activeAccountId == accountId) {
            runCatching { AccessMode.entries.forEach { sessionManager.backend(it).clearAuth() } }
            clearWebViewStorage()
        }
        wipeAccountFiles(accountId, cookiesOnly = !deleteCache)

        accountStore.remove(accountId)

        // 若删的是当前账号：切到剩余账号或登出
        if (AccountContext.activeAccountId == accountId) {
            val remaining = accountStore.list()
            if (remaining.isNotEmpty()) {
                switchToLocked(remaining.first().accountId)
            } else {
                holder.clearInMemorySessionState()
                AccountContext.activeAccountId = null
                sessionManager.reconfigureForAnonymous()
                accountStore.clearActive()
                refreshNotifications(context)
            }
        }
        Log.i(TAG, "removeAccount(${accountId.redactUrl()}, deleteCache=$deleteCache) done")
        withContext(Dispatchers.Main) {
            holder.switchNotice = if (deleteCache) AppStrings.current.accountDeletedWithCache(account.nickname ?: account.accountId)
                else AppStrings.current.accountDeletedKeepCache(account.nickname ?: account.accountId)
            if (retainedSportsWrite) {
                holder.switchNotice = AppStrings.current.accountDeletedSportsGuard
            }
        }
        return true
    }

    /**
     * 登出当前账号：清当前 session cookies + 内存态，保留账号记录与缓存。
     * 下次切换该账号时需重新走 CAS（可能 MFA）。
     */
    suspend fun logoutCurrent() = changeIdentity {
        val id = AccountContext.activeAccountId ?: return@changeIdentity
        // 清正在用的 jar（取消 debounce 写盘），不要另 new 一份同名 jar：活着的那份仍会把 TGC 写回
        runCatching {
            AccessMode.entries.forEach { sessionManager.backend(it).clearAuth() }
        }
        clearWebViewStorage()
        AccountContext.activeAccountId = null
        holder.clearInMemorySessionState()
        sessionManager.reconfigureForAnonymous()
        accountStore.clearActive()
        refreshNotifications(context)
        Log.i(TAG, "logoutCurrent(${id.redactUrl()}) done")
    }

    /** 新增账号失败后退回原账号（没有原账号就回到未登录）。 */
    private suspend fun rollbackTo(previousActiveId: String?) {
        holder.clearInMemorySessionState()
        // 失败的新增流程也可能接触学校网页；回滚前再次发布清理屏障。
        clearWebViewStorage()
        val prev = previousActiveId?.let { accountStore.get(it) }
        if (prev != null) {
            sessionManager.reconfigureForAccount(AccountContext.suffixFor(prev.accountId))
            holder.loadIdentityFromAccount(prev)
            accountStore.setActive(prev.accountId)
            // clearInMemorySessionState 把网络探测结果也清了，回滚后补测一次
            runCatching { holder.ensureCampusDetected() }
        } else {
            sessionManager.reconfigureForAnonymous()
            AccountContext.activeAccountId = null
        }
    }

    /**
     * 清掉某账号命名空间下的落盘数据。[cookiesOnly] 时只清会话 cookie，否则连本地缓存、
     * 头像、Agent 配置（含 API Key）与对话、Room 自定义课程一并清。
     * 直接按该账号的后缀清，不去临时改全局 [AccountContext]。
     */
    private suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean, keep: Set<String> = emptySet()) {
        val app = context.applicationContext
        val suffix = AccountContext.suffixFor(accountId)
        SessionBackend.wipe(suffix)
        if (cookiesOnly) return

        val cleanup = AccountCleanup()
        // 放在最前面：后面任何一步没删成，也不会把这个账号的内容从云端一起删掉
        cleanup.step { com.xjtu.toolbox.archive.AppArchiveUx.forgetSyncBaseline(app) }
        if ("cache:data_cache" !in keep) {
            cleanup.step {
                check(com.xjtu.toolbox.data.DataCache.deleteDirectory(File(app.cacheDir, "data_cache$suffix"))) { "页面缓存没删干净" } // l10n-ignore
                com.xjtu.toolbox.venue.VenueOrderCache.invalidate(accountId)
            }
        }
        for (name in listOf("avatar$suffix.jpg", "avatar$suffix.url")) {
            if ("cache:$name" !in keep) cleanup.step { deleteFile(File(app.cacheDir, name)) }
        }
        // 单独的索引行可能没有对应的目录。回滚加号时，已有的索引和正文一起保留。
        if ("files:agent_sessions$suffix" !in keep) {
            cleanup.step { writeSessionIndex(File(app.filesDir, "agent_sessions$suffix/index.json"), null) }
        }
        if ("prefs:library_log" !in keep) {
            // clearAccount 已在 AndroidKeyValueStore.clear 的同一把锁里连时间戳一起清；这里不再补清，免得误删并发新写入的时间戳
            cleanup.step { LibraryLog.clearAccount(accountId) }
        }
        // 好友课表由所有账号共用一个 store，只能移除对应的两个键。
        cleanup.step {
            val friends = recordPreferences(app, "friend_timetables").edit()
            val doomedFriends = friendKeys(suffix).filter { "friend:$it" !in keep }
            for (key in doomedFriends) friends.remove(key)
            // 提交与时间戳清理放进同一把锁，避免并发写入的新值被误删时间戳
            com.xjtu.toolbox.platform.AndroidWrittenAtStore.withLock {
                check(friends.commit()) { "清理好友课表失败" } // l10n-ignore
                runCatching {
                    doomedFriends.forEach { com.xjtu.toolbox.platform.AndroidWrittenAtStore.remove(app, "friend_timetables", it) }
                }
            }
        }
        // Removing login/cache data does not establish the outcome of a school request.
        for (name in accountFileNames(suffix)) {
            if ("files:$name" !in keep) cleanup.step { deleteFile(File(app.filesDir, name)) }
        }
        for (name in ACCOUNT_PREFS) {
            if (name != "library_log" && "prefs:$name" !in keep) {
                // 有几个店名的后缀规则不同（见 AccountPreferences.stores），两种都清
                for (key in (AccountPreferences.stores(name, accountId) + (name + suffix)).distinct()) {
                    cleanup.step {
                        val prefs = recordPreferences(app, key)
                        com.xjtu.toolbox.platform.AndroidWrittenAtStore.withLock {
                            // 提交失败或抛异常时保留时间戳，避免重启后数据丢失对应的写入时间
                            check(prefs.edit().clear().commit()) { "清理账号记录失败" } // l10n-ignore
                            runCatching { com.xjtu.toolbox.platform.AndroidWrittenAtStore.clearStore(app, key) }
                        }
                    }
                }
            }
        }
        // 共用存储里带这个账号后缀的键；加号失败回退（keep 非空）时原来就有数据，不动
        if (keep.isEmpty()) {
            cleanup.step {
                val library = app.getSharedPreferences("library_favorites", Context.MODE_PRIVATE)
                val doomed = library.all.keys.filter { it.endsWith(suffix) }
                com.xjtu.toolbox.platform.AndroidWrittenAtStore.withLock {
                    check(library.edit().apply { doomed.forEach(::remove) }.commit()) { "清理座位收藏失败" } // l10n-ignore
                    runCatching {
                        doomed.forEach { com.xjtu.toolbox.platform.AndroidWrittenAtStore.remove(app, "library_favorites", it) }
                    }
                }
            }
            cleanup.step { AccountPreferences.clearSharedKeys(accountId) }
        }
        // 加密的 Agent 配置（API Key）：文件不存在就别为了清它去创建
        val secureName = "agent_config_secure$suffix"
        if ("secure" !in keep && File(app.applicationInfo.dataDir, "shared_prefs/$secureName.xml").exists()) {
            // 密钥坏了会打不开，整个文件删掉也算清了
            val cleared = runCatching { SecurePrefs.open(app, secureName).edit().clear().commit() }.getOrDefault(false)
            if (!cleared) cleanup.step { check(app.deleteSharedPreferences(secureName)) { "清理小岱设置失败" } } // l10n-ignore
        }
        // 加密存储打不开时旧版会退回明文的 `<名>_fallback`，里面可能有 API Key（#1027）
        if ("secure" !in keep && File(app.applicationInfo.dataDir, "shared_prefs/${secureName}_fallback.xml").exists()) {
            cleanup.step { check(app.getSharedPreferences("${secureName}_fallback", Context.MODE_PRIVATE).edit().clear().commit()) { "清理小岱设置失败" } } // l10n-ignore
        }
        if ("room:custom_courses" !in keep) {
            cleanup.step { AppDatabase.getInstance(app).customCourseDao().deleteByAccount(accountId) }
        }
        if (CALENDAR_STATE !in keep) {
            cleanup.step { CalendarSyncIds.clearAccount(accountId) }
        }
        cleanup.finish()
    }

    private fun deleteFile(file: File) = check(file.deleteRecursively()) { "${file.name} 没删干净" } // l10n-ignore

    /** [wipeAccountFiles] 会清的各项里，此刻已有内容的那些（键与 keep 参数同一口径）。 */
    private suspend fun existingAccountData(accountId: String): Set<String> {
        val app = context.applicationContext
        val suffix = AccountContext.suffixFor(accountId)
        return buildSet {
            if (File(app.cacheDir, "data_cache$suffix").exists()) add("cache:data_cache")
            for (name in listOf("avatar$suffix.jpg", "avatar$suffix.url")) {
                if (File(app.cacheDir, name).exists()) add("cache:$name")
            }
            for (name in accountFileNames(suffix)) {
                if (File(app.filesDir, name).exists()) add("files:$name")
            }
            if (runCatching { "agent_sessions$suffix" in sessionIndexDirectories() }.getOrDefault(true)) {
                add("files:agent_sessions$suffix")
            }
            val friends = recordPreferences(app, "friend_timetables")
            for (key in friendKeys(suffix)) {
                if (runCatching { friends.contains(key) }.getOrDefault(true)) add("friend:$key")
            }
            val stored = runCatching { recordPreferenceNames() }.getOrNull()
            for (name in ACCOUNT_PREFS) {
                // 有几个店名的后缀规则不同（见 AccountPreferences.stores），两种都看
                val keys = (AccountPreferences.stores(name, accountId) + (name + suffix)).distinct()
                if (name in RECORD_PREFS && (stored == null || keys.any { it in stored })) {
                    add("prefs:$name")
                    continue
                }
                if (runCatching { keys.any { app.getSharedPreferences(it, Context.MODE_PRIVATE).all.isNotEmpty() } }
                        .getOrDefault(true)) add("prefs:$name")
            }
            if (File(app.applicationInfo.dataDir, "shared_prefs/agent_config_secure$suffix.xml").exists()) add("secure")
            // 只同步过教务课表的账号也有日历标识，与自建课程是否存在无关。
            if (runCatching { CalendarSyncIds.hasStoredIdentity(accountId) }.getOrDefault(true)) add(CALENDAR_STATE)
            // 查不到就当有，宁可留下也不误删
            if (runCatching { AppDatabase.getInstance(app).customCourseDao().existsByAccount(accountId) }
                    .getOrDefault(true)) add("room:custom_courses")
        }
    }

    companion object {
        private const val TAG = "AccountManager"
        private const val CALENDAR_STATE = "prefs:calendar_sync_ids"

        /**
         * 加号、切号、删号之后把后台提醒重新排一遍。各 Scheduler 的 apply 只在进程启动时跑：新装后第一次登录时
         * 没有账号、全被 cancel 掉，登录后不重排的话，默认开着的新成绩提醒等要到下次冷启动才开始（#1028）。
         */
        fun refreshAccountReminders(context: Context) {
            com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(context)
            com.xjtu.toolbox.notification.StudySeatReminders.requestSync(context)
            com.xjtu.toolbox.notification.SwipeReminders.requestSync(context)
            com.xjtu.toolbox.notification.TimedReminderAlarms.requestSync(context)
            com.xjtu.toolbox.notification.LibraryCountdownNotifier.syncFromStore(context)
            runCatching {
                com.xjtu.toolbox.notification.NoticeWatchScheduler.apply(context)
                com.xjtu.toolbox.notification.ScheduleWatchScheduler.apply(context)
                com.xjtu.toolbox.notification.LmsDeadlineScheduler.apply(context)
                com.xjtu.toolbox.notification.GradeWatchScheduler.apply(context)
                com.xjtu.toolbox.notification.CampusCardWatchScheduler.apply(context)
            }.onFailure { android.util.Log.w(TAG, "重排后台提醒失败", it) } // l10n-ignore
        }

        private fun friendKeys(suffix: String) = listOf("list$suffix", "overlay$suffix")

        private fun accountFileNames(suffix: String) = listOf("agent_sessions$suffix", "agent_images$suffix", "term_reports$suffix",
            "avatar$suffix.jpg", "avatar$suffix.url", "avatar_custom$suffix.jpg")

        private val RECORD_PREFS = setOf(
            "library_log", "major_history", "lms_due", "lms_submit_log",
            "attendance_records_ug", "attendance_records_pg", "inbox", "self_todos",
        )

        /** 按账号后缀存放的 store 名：各端共用的在 [AccountPreferences.names]，这里只补安卓自己的。各 Store 自己拼后缀，改名要同步。 */
        private val ACCOUNT_PREFS =
            (AccountPreferences.names + listOf("library_seat_fact", "library_status", "course_colors_seen") + RECORD_PREFS).distinct()
    }
}

/**
 * AppLoginState 的最小契约。MainActivity.AppLoginState 实现此接口，
 * 让 AccountManager 不直接依赖 AppLoginState 具体类型，便于测试与隔离。
 */
interface AppLoginStateHolder {
    var accountId: String
    var savedUsername: String
    var savedPassword: String
    var accountType: AccountType
    var activeUsername: String
    var cachedNickname: String?
    var ywtbUserInfo: com.xjtu.toolbox.ywtb.UserInfo?
    /**
     * 账号切换/新增/删除的即时事件：UI 层用 `LaunchedEffect` 监听后弹 Snackbar / Toast。
     *
     * 设计为"一次性事件"模式：消费后由消费者调用 [consumeSwitchNotice] 重置为 null，
     * 避免配置变更/重组时重复弹出。
     */
    var switchNotice: String?
    fun clearInMemorySessionState()
    fun loadIdentityFromAccount(account: Account)
    suspend fun ensureCampusDetected()
    /** 取出并清空切换通知。 */
    fun consumeSwitchNotice(): String?
}
