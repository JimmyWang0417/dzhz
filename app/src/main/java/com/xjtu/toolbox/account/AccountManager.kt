package com.xjtu.toolbox.account

import android.content.Context
import android.util.Log
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.data.SecurePrefs
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.recordPreferences
import com.xjtu.toolbox.data.writeSessionIndex
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.schedule.CalendarSyncIds
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 多账号的安卓宿主。切换、新增、登录、退出、删除的步骤在 [AccountTransactions]，各端共用；
 * 这里只管安卓自己的事：界面状态、WebView 存储、本地文件和数据库的清理、通知与小组件。
 *
 * 同一时刻只有一个账号在用，其余账号的 cookie 和缓存留在各自的命名空间里，切回时直接复用。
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

    /** 账号事务和「读已提交的账号」共用一把锁，免得读到切了一半的身份。 */
    private val switchLock = Mutex()

    /** 账号页随账号重建，事务和清理由进程级的它持有，不跟着页面取消。 */
    private val transactionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val transactions by lazy {
        AccountTransactions(accountStore, Host(), sessionManager, switchLock, transactionScope, Dispatchers.IO)
    }

    internal var identityChanging by mutableStateOf(false)
        private set
    internal var reopenAccountsAfterFailedAdd by mutableStateOf(false)
        private set

    internal fun consumeReopenAccountsAfterFailedAdd(): Boolean {
        if (!reopenAccountsAfterFailedAdd) return false
        reopenAccountsAfterFailedAdd = false
        return true
    }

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

    override suspend fun switchTo(accountId: String): Account? = transactions.switchTo(accountId)

    override suspend fun addAccount(username: String, password: String, accountType: AccountType): Result<Account> =
        transactions.addAccount(username, password, accountType)

    override suspend fun updatePassword(accountId: String, newPassword: String) =
        transactions.updatePassword(accountId, newPassword)

    /** 删除账号：未核对的体育办理保护单独保留，重新添加同一账号仍生效。 */
    override suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean =
        transactions.removeAccount(accountId, deleteCache)

    /** 登出当前账号：清登录状态，保留账号记录与缓存。 */
    suspend fun logoutCurrent() = transactions.logoutCurrent()

    /** 「我的」页登录。返回本次激活的快照，页面据此认出是不是刚登录的这一次。 */
    internal suspend fun loginFromProfile(username: String, password: String, accountType: AccountType): AccountActivation? =
        transactions.login(Account(username, password, accountType)) { committedAccountLocked { _, activation -> activation } }

    /**
     * 更新当前账号昵称（YWTB 拉取到全名后缓存）。
     */
    fun updateNickname(accountId: String, nickname: String?) {
        if (nickname.isNullOrBlank()) return
        accountStore.update(accountId) { it.copy(nickname = nickname) }
    }

    private inner class Host : AccountTransactionHost {
        private var ownerBefore: String? = null

        override val loadedAccountId: String? get() = holder.accountId.ifEmpty { null }
        override fun clearInMemorySessionState() = holder.clearInMemorySessionState()
        override fun cancelPendingLogins() = holder.cancelSiteLogins()

        /**
         * 清空 WebView 的 cookie 和 localStorage / IndexedDB，并作废一网通办令牌。不少校内页面把令牌存在
         * localStorage，WebVPN 下各站点还共用同一个 origin；内置浏览器又会把统一认证的登录状态同步进 WebView。
         * 不清的话换了账号打开网页还是上一个人。清理标记失败由 WebView 屏障保留，不能中断身份切换或回滚。
         */
        override fun clearWebStorage(ownerChanged: Boolean) {
            com.xjtu.toolbox.auth.CampusProbe.ywtbToken = null
            if (ownerChanged) markAccountSwitched(context)
            webStorageCleanup(context)
        }

        override fun reconfigureForAccount(suffix: String) = sessionManager.reconfigureForAccount(suffix)
        override fun reconfigureForAnonymous() = sessionManager.reconfigureForAnonymous()
        override fun loadIdentityFromAccount(account: Account) = holder.loadIdentityFromAccount(account)
        override fun clearCurrentAuth() = sessionManager.clearCredentials()
        override suspend fun ensureCampusDetected() = holder.ensureCampusDetected()

        override fun updateActivePassword(accountId: String, newPassword: String) {
            holder.savedPassword = newPassword
            // 用户亲手填的：哪怕和原来一样也解除密码熔断，让统一认证实际验一次
            sessionManager.setCredentials(accountId, newPassword, userConfirmed = true)
        }

        override suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean) =
            this@AccountManager.wipeAccountFiles(accountId, cookiesOnly)

        override suspend fun withAccountRemoval(account: Account, deleteCache: Boolean, remove: suspend () -> Unit) {
            if (deleteCache) com.xjtu.toolbox.notification.withExamReminderCacheCleared(account.accountId, remove) else remove()
        }

        override fun onIdentityChanging(changing: Boolean) {
            if (changing) ownerBefore = AccountContext.activeAccountId
            else if (ownerBefore != AccountContext.activeAccountId) {
                runCatching { com.xjtu.toolbox.notification.ReminderNotifier.cancelScheduleChange(context) }
            }
            identityChanging = changing
            if (changing) return
            // 切号、登出、删号后桌面小组件立刻换成新账号的（或清空），不等下一次定时刷新
            // 待办、校园卡按当前账号后缀读缓存，同样要重画；各自 runCatching，一个失败不拦其他
            runCatching { com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context) }
            runCatching { com.xjtu.toolbox.widget.TodoWidgetUpdater.requestUpdate(context) }
            // 智能卡片已由课表那次带着重画
            runCatching { com.xjtu.toolbox.widget.CampusCardWidgetUpdater.requestUpdate(context, refreshSmartWidget = false) }
        }

        override fun refreshNotifications() = this@AccountManager.refreshNotifications(context)

        override suspend fun onActivated(account: Account, added: Boolean) {
            val name = account.nickname ?: account.accountId
            showNotice(if (added) AppStrings.current.accountAddedAndSwitched(name) else AppStrings.current.accountSwitchedTo(name))
        }

        override suspend fun onRemoved(account: Account, deleteCache: Boolean) {
            val name = account.nickname ?: account.accountId
            val sportsGuardKept = deleteCache &&
                com.xjtu.toolbox.sports.SportsWriteStore.forAccount(context, account.accountId).read() != null
            showNotice(when {
                sportsGuardKept -> AppStrings.current.accountDeletedSportsGuard
                deleteCache -> AppStrings.current.accountDeletedWithCache(name)
                else -> AppStrings.current.accountDeletedKeepCache(name)
            })
        }

        // 发起的页面已经卸载，失败由这里提示；添加失败的还要回到账号管理页
        override fun onAddFailure(error: Throwable) {
            reopenAccountsAfterFailedAdd = true
            com.xjtu.toolbox.platform.showFailure(com.xjtu.toolbox.error.FriendlyError.of(error, AppStrings.current.accountAddAction))
        }

        override fun onRemoveFailure(error: Throwable) =
            com.xjtu.toolbox.platform.showFailure(com.xjtu.toolbox.error.FriendlyError.of(error, AppStrings.current.accountDeleteAction))

        /** 界面状态要在主线程写。 */
        private suspend fun showNotice(text: String) = withContext(Dispatchers.Main) { holder.switchNotice = text }
    }

    /**
     * 清掉某账号命名空间下的落盘数据。[cookiesOnly] 时只清会话 cookie，否则连本地缓存、
     * 头像、Agent 配置（含 API Key）与对话、Room 自定义课程一并清。
     * 直接按该账号的后缀清，不去临时改全局 [AccountContext]。
     */
    private suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean) {
        val app = context.applicationContext
        val suffix = AccountContext.suffixFor(accountId)
        SessionBackend.wipe(suffix)
        if (cookiesOnly) return
        com.xjtu.toolbox.inbox.InboxStore.clearAccount(accountId)

        val cleanup = AccountCleanup()
        // 放在最前面：后面任何一步没删成，也不会把这个账号的内容从云端一起删掉
        cleanup.step { com.xjtu.toolbox.archive.AppArchiveUx.forgetSyncBaseline(app) }
        cleanup.step {
            check(com.xjtu.toolbox.data.DataCache.deleteDirectory(File(app.cacheDir, "data_cache$suffix"))) { "页面缓存没删干净" } // l10n-ignore
            com.xjtu.toolbox.venue.VenueOrderCache.invalidate(accountId)
        }
        for (name in listOf("avatar$suffix.jpg", "avatar$suffix.url")) {
            cleanup.step { deleteFile(File(app.cacheDir, name)) }
        }
        // 单独的索引行可能没有对应的目录
        cleanup.step { writeSessionIndex(File(app.filesDir, "agent_sessions$suffix/index.json"), null) }
        // clearAccount 已在 AndroidKeyValueStore.clear 的同一把锁里连时间戳一起清；这里不再补清，免得误删并发新写入的时间戳
        cleanup.step { LibraryLog.clearAccount(accountId) }
        // 好友课表由所有账号共用一个 store，只能移除对应的两个键。
        cleanup.step {
            val friends = recordPreferences(app, "friend_timetables").edit()
            val doomedFriends = friendKeys(suffix)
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
            cleanup.step { deleteFile(File(app.filesDir, name)) }
        }
        for (name in ACCOUNT_PREFS) {
            if (name != "library_log") {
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
        // 共用存储里带这个账号后缀的键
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
        // 加密的 Agent 配置（API Key）：文件不存在就别为了清它去创建
        val secureName = "agent_config_secure$suffix"
        if (File(app.applicationInfo.dataDir, "shared_prefs/$secureName.xml").exists()) {
            // 密钥坏了会打不开，整个文件删掉也算清了
            val cleared = runCatching { SecurePrefs.open(app, secureName).edit().clear().commit() }.getOrDefault(false)
            if (!cleared) cleanup.step { check(app.deleteSharedPreferences(secureName)) { "清理小岱设置失败" } } // l10n-ignore
        }
        // 加密存储打不开时旧版会退回明文的 `<名>_fallback`，里面可能有 API Key（#1027）
        if (File(app.applicationInfo.dataDir, "shared_prefs/${secureName}_fallback.xml").exists()) {
            cleanup.step { check(app.getSharedPreferences("${secureName}_fallback", Context.MODE_PRIVATE).edit().clear().commit()) { "清理小岱设置失败" } } // l10n-ignore
        }
        cleanup.step { AppDatabase.getInstance(app).customCourseDao().deleteByAccount(accountId) }
        cleanup.step { CalendarSyncIds.clearAccount(accountId) }
        cleanup.finish()
    }

    private fun deleteFile(file: File) = check(file.deleteRecursively()) { "${file.name} 没删干净" } // l10n-ignore

    companion object {
        private const val TAG = "AccountManager"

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

    /** 停下正在跑的站点登录，身份不动。 */
    fun cancelSiteLogins() {}
    fun loadIdentityFromAccount(account: Account)
    suspend fun ensureCampusDetected()
    /** 取出并清空切换通知。 */
    fun consumeSwitchNotice(): String?
}
