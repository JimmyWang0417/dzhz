package com.xjtu.toolbox.account

import com.xjtu.toolbox.sports.forAccount
import android.content.Context
import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.SecurePrefs
import com.xjtu.toolbox.data.recordPreferenceNames
import com.xjtu.toolbox.data.recordPreferences
import com.xjtu.toolbox.data.sessionIndexDirectories
import com.xjtu.toolbox.data.writeSessionIndex
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.schedule.CalendarSyncIds
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Android 账号宿主。账号事务由 [AccountTransactions] 统一编排，宿主负责会话、WebView、
 * 本地缓存、提醒与界面通知。账号页会随会话重建，切换和清理由进程级作用域持有。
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

    private val transactions = AccountTransactions(accountStore, AndroidAccountHost(), switchLock, Dispatchers.IO)

    private suspend fun <T> runInTransactionScope(block: suspend () -> T): T =
        transactionScope.async { block() }.await()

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

    override suspend fun switchTo(accountId: String): Account? = runInTransactionScope {
        transactions.switchTo(accountId)
    }

    override suspend fun addAccount(
        username: String,
        password: String,
        accountType: AccountType,
    ): Result<Account> = runInTransactionScope {
        transactions.addAccount(username, password, accountType)
    }

    override suspend fun updatePassword(accountId: String, newPassword: String) {
        transactions.updatePassword(accountId, newPassword)
    }

    fun updateNickname(accountId: String, nickname: String?) {
        if (nickname.isNullOrBlank()) return
        accountStore.update(accountId) { it.copy(nickname = nickname) }
    }

    /** 首登验证、账号落库、会话换绑和激活快照仍在同一把切换锁内。 */
    internal suspend fun loginFromProfile(
        state: AppLoginState,
        username: String,
        password: String,
    ) = withContext(Dispatchers.IO) {
        transactions.loginFromProfile(
            username, password, state.accountType,
            verify = {
                state.prepareCredentialsForLogin(username, password)
                state.ensureCampusDetected()
                sessionManager.purgeAnonymousSession()
                sessionManager.ensureSite(LoginType.JWXT, userInitiated = true)
                verification()
            },
            adoptAnonymousSession = sessionManager::adoptAnonymousSession,
            discardPreparedCredentials = state::discardPreparedCredentials,
            onCommitted = {
                state.finishPreparedLogin()
                committedAccountLocked { _, activation -> activation }
            },
        )
    }

    override suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean = runInTransactionScope {
        transactions.removeAccount(accountId, deleteCache)
    }

    suspend fun logoutCurrent() = runInTransactionScope { transactions.logoutCurrent() }

    private fun verification(nickname: String? = null) = AccountVerification(
        nickname = nickname,
        fpVisitorId = sessionManager.fpVisitorId,
        rsaPublicKey = sessionManager.cachedRsaKey,
    )

    private inner class AndroidAccountHost : AccountTransactionHost {
        override val loadedAccountId get() = holder.accountId

        override fun onIdentityChanging(changing: Boolean) {
            identityChanging = changing
            if (changing) return
            // 桌面组件按当前账号读缓存，切换结束后分别重画。智能卡片由课表一起刷新。
            runCatching { com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context) }
            runCatching { com.xjtu.toolbox.widget.TodoWidgetUpdater.requestUpdate(context) }
            runCatching {
                com.xjtu.toolbox.widget.CampusCardWidgetUpdater.requestUpdate(context, refreshSmartWidget = false)
            }
        }

        override fun clearInMemorySessionState() = holder.clearInMemorySessionState()

        override fun clearWebStorage() = clearWebStorage(crossAccount = true)

        override fun clearWebStorage(crossAccount: Boolean) {
            // CAS 的 TGC 和校内网页的本地令牌都不能跨账号复用。清理标记失败由 WebView 屏障保留。
            com.xjtu.toolbox.auth.CampusProbe.ywtbToken = null
            if (crossAccount) markAccountSwitched(context)
            webStorageCleanup(context)
        }

        override fun reconfigureForAccount(suffix: String) = sessionManager.reconfigureForAccount(suffix)
        override fun reconfigureForAnonymous() = sessionManager.reconfigureForAnonymous()
        override fun loadIdentityFromAccount(account: Account) = holder.loadIdentityFromAccount(account)
        override suspend fun ensureCampusDetected() = holder.ensureCampusDetected()

        override suspend fun verifyAccount(account: Account): AccountVerification {
            sessionManager.ensureSite(LoginType.JWXT, userInitiated = true)
            sessionManager.ensureSite(LoginType.YWTB, userInitiated = true)
            return verification(holder.ywtbUserInfo?.userName)
        }

        override fun updateActivePassword(accountId: String, newPassword: String) {
            holder.savedPassword = newPassword
            // 即使密码未变，用户手动确认也要解除密码失效熔断。
            sessionManager.setCredentials(accountId, newPassword, userConfirmed = true)
        }

        override fun clearCurrentAuth() {
            AccessMode.entries.forEach { sessionManager.backend(it).clearAuth() }
        }

        override suspend fun existingAccountData(accountId: String) =
            this@AccountManager.existingAccountData(accountId)

        override suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean, keep: Set<String>) =
            this@AccountManager.wipeAccountFiles(accountId, cookiesOnly, keep)

        override fun refreshNotifications() = this@AccountManager.refreshNotifications(context)

        override suspend fun onActivated(account: Account, added: Boolean) {
            withContext(Dispatchers.Main) {
                val name = account.nickname ?: account.accountId
                holder.switchNotice = if (added) "已添加并切换到「$name」" else "已切换到「$name」"
            }
        }

        override fun onAddFailure(error: Throwable) {
            // 原发起页可能已卸载。
            com.xjtu.toolbox.platform.showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(error, "添加账号"))
        }

        override suspend fun withAccountRemoval(account: Account, deleteCache: Boolean, remove: suspend () -> Unit) {
            val id = account.accountId
            val name = account.nickname ?: id
            if (deleteCache) {
                com.xjtu.toolbox.notification.withExamReminderCacheCleared(id) {
                    com.xjtu.toolbox.notification.CommunityWatch().clearAccount(id)
                    com.xjtu.toolbox.inbox.InboxStore.clearAccount(id)
                    val retainedSportsWrite = com.xjtu.toolbox.sports.SportsWriteStore.forAccount(context, id).read() != null
                    remove()
                    withContext(Dispatchers.Main) {
                        holder.switchNotice = if (retainedSportsWrite) {
                            "已删除账号及缓存；未核对的体育办理保护仍保留，重新添加该账号后可核对或恢复。"
                        } else {
                            "已彻底删除账号「$name」及本地缓存"
                        }
                    }
                }
            } else {
                remove()
                withContext(Dispatchers.Main) {
                    holder.switchNotice = "已删除账号「$name」（保留缓存）"
                }
            }
        }
    }

    /**
     * 清掉某账号命名空间下的落盘数据。[cookiesOnly] 时只清会话 cookie，否则连本地缓存、
     * 头像、Agent 配置（含 API Key）与对话、Room 自定义课程一并清。
     * 直接按该账号的后缀清，不去临时改全局 [AccountContext]。
     */
    private suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean, keep: Set<String>) {
        val app = context.applicationContext
        val suffix = AccountContext.suffixFor(accountId)
        SessionBackend.wipe(suffix)
        if (cookiesOnly) return

        if ("cache:data_cache" !in keep) {
            runCatching { com.xjtu.toolbox.data.DataCache.deleteDirectory(File(app.cacheDir, "data_cache$suffix")) }
        }
        for (name in listOf("avatar$suffix.jpg", "avatar$suffix.url")) {
            if ("cache:$name" !in keep) runCatching { File(app.cacheDir, name).delete() }
        }
        // 单独的索引行可能没有对应的目录。回滚加号时，已有的索引和正文一起保留。
        if ("files:agent_sessions$suffix" !in keep) {
            writeSessionIndex(File(app.filesDir, "agent_sessions$suffix/index.json"), null)
        }
        if ("prefs:library_log" !in keep) LibraryLog.clearAccount(accountId)
        // 好友课表由所有账号共用一个 store，按 scheduleSuffix 只移除对应的两个键以保留回滚快照。
        val friendSuffix = AccountContext.scheduleSuffix(accountId)
        val friends = recordPreferences(app, "friend_timetables").edit()
        for (key in friendKeys(friendSuffix)) if ("friend:$key" !in keep) friends.remove(key)
        check(friends.commit()) { "清理好友课表失败" }
        // Removing login/cache data does not establish the outcome of a school request.
        for (name in accountFileNames(suffix)) {
            if ("files:$name" !in keep) runCatching { File(app.filesDir, name).deleteRecursively() }
        }
        val savedIds = runCatching { accountStore.list().map { it.accountId } }.getOrNull()
        for (name in ACCOUNT_PREFS) {
            if (name != "library_log" && "prefs:$name" !in keep) {
                for (key in AccountPreferences.cleanupStores(name, accountId, savedIds)) {
                    val prefs = recordPreferences(app, key)
                    if (name in RECORD_PREFS) check(prefs.edit().clear().commit()) { "清理账号记录失败" }
                    else runCatching { prefs.edit().clear().commit() }
                }
            }
        }
        // 加密的 Agent 配置（API Key）：文件不存在就别为了清它去创建
        val secureName = "agent_config_secure$suffix"
        if ("secure" !in keep && File(app.applicationInfo.dataDir, "shared_prefs/$secureName.xml").exists()) {
            runCatching { SecurePrefs.open(app, secureName).edit().clear().commit() }
        }
        // 加密存储打不开时旧版会退回明文的 `<名>_fallback`，里面可能有 API Key（#1027）
        if ("secure" !in keep && File(app.applicationInfo.dataDir, "shared_prefs/${secureName}_fallback.xml").exists()) {
            runCatching { app.getSharedPreferences("${secureName}_fallback", Context.MODE_PRIVATE).edit().clear().commit() }
        }
        if ("room:custom_courses" !in keep) {
            runCatching { AppDatabase.getInstance(app).customCourseDao().deleteByAccount(accountId) }
        }
        if (CALENDAR_STATE !in keep) {
            runCatching { CalendarSyncIds.clearAccount(accountId) }
        }
    }

    /** [wipeAccountFiles] 会清的各项里，此刻已有内容的那些（键与 keep 参数同一口径）。 */
    private suspend fun existingAccountData(accountId: String): Set<String> {
        val app = context.applicationContext
        val suffix = AccountContext.suffixFor(accountId)
        val friendSuffix = AccountContext.scheduleSuffix(accountId)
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
            for (key in friendKeys(friendSuffix)) {
                if (runCatching { friends.contains(key) }.getOrDefault(true)) add("friend:$key")
            }
            val stored = runCatching { recordPreferenceNames() }.getOrNull()
            for (name in ACCOUNT_PREFS) {
                val keys = AccountPreferences.stores(name, accountId)
                if (name in RECORD_PREFS && (stored == null || keys.any { it in stored })) {
                    add("prefs:$name")
                    continue
                }
                if (runCatching {
                        keys.any { key ->
                            app.getSharedPreferences(key, Context.MODE_PRIVATE).all.isNotEmpty()
                        }
                    }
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
            com.xjtu.toolbox.notification.LibraryCountdownNotifier.syncFromStore(context)
            runCatching {
                com.xjtu.toolbox.notification.NoticeWatchScheduler.apply(context)
                com.xjtu.toolbox.notification.ScheduleWatchScheduler.apply(context)
                com.xjtu.toolbox.notification.LmsDeadlineScheduler.apply(context)
                com.xjtu.toolbox.notification.GradeWatchScheduler.apply(context)
                com.xjtu.toolbox.notification.CampusCardWatchScheduler.apply(context)
            }.onFailure { android.util.Log.w(TAG, "重排后台提醒失败") }
        }

        private fun friendKeys(suffix: String) = listOf("list$suffix", "overlay$suffix")

        private fun accountFileNames(suffix: String) = listOf("agent_sessions$suffix", "agent_images$suffix",
            "avatar$suffix.jpg", "avatar$suffix.url", "avatar_custom$suffix.jpg")

        private val RECORD_PREFS = setOf(
            "library_log", "major_history", "lms_due", "lms_submit_log",
            "attendance_records_ug", "attendance_records_pg", "inbox", "self_todos",
        )

        private val ACCOUNT_PREFS = (AccountPreferences.names + "library_seat_fact" + RECORD_PREFS).distinct()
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
