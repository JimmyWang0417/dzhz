package com.xjtu.toolbox.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountCleanup
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.account.AccountTransactionHost
import com.xjtu.toolbox.account.AccountTransactions
import com.xjtu.toolbox.account.AccountsController
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.platform.showFailure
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 账号页的控制器。切换、新增、登录、退出、删除的步骤在 [AccountTransactions]，各端共用。 */
internal class DesktopAccounts(private val auth: DesktopAuth) : AccountsController {
    override fun accountList(): List<Account> = auth.accountStore.list()

    override suspend fun switchTo(accountId: String): Account? = auth.transactions.switchTo(accountId)

    override suspend fun addAccount(username: String, password: String, accountType: AccountType): Result<Account> =
        auth.transactions.addAccount(username, password, accountType)

    override suspend fun updatePassword(accountId: String, newPassword: String) =
        auth.transactions.updatePassword(accountId, newPassword)

    override suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean =
        auth.transactions.removeAccount(accountId, deleteCache)
}

/** 账号事务里桌面自己的那部分：登录宿主的界面状态，和本端文件的清理。 */
internal class DesktopAccountHost(private val auth: DesktopAuth) : AccountTransactionHost {
    override val loadedAccountId: String? get() = auth.activeAccountId
    override fun clearInMemorySessionState() = auth.cancelPrewarm()
    override fun cancelPendingLogins() = auth.cancelPrewarm()
    override fun clearWebStorage(ownerChanged: Boolean) = Unit // 桌面没有内置浏览器
    override fun reconfigureForAccount(suffix: String) = auth.sessionManager.reconfigureForAccount(suffix)
    override fun reconfigureForAnonymous() = auth.dropToAnonymous()
    override fun loadIdentityFromAccount(account: Account) = auth.loadAccount(account)
    override fun clearCurrentAuth() = auth.sessionManager.clearCredentials()
    override suspend fun ensureCampusDetected() = auth.detectAccessMode()

    override fun updateActivePassword(accountId: String, newPassword: String) {
        // 用户亲手填的：哪怕和原来一样也解除密码熔断，让统一认证实际验一次
        auth.sessionManager.setCredentials(accountId, newPassword, userConfirmed = true)
    }

    override suspend fun wipeAccountFiles(accountId: String, cookiesOnly: Boolean) = withContext(Dispatchers.IO) {
        SessionBackend.wipe(AccountContext.suffixFor(accountId))
        if (!cookiesOnly) wipeDesktopCaches(accountId)
    }

    override suspend fun withAccountRemoval(account: Account, deleteCache: Boolean, remove: suspend () -> Unit) {
        if (deleteCache) com.xjtu.toolbox.notification.withExamReminderCacheCleared(account.accountId, remove) else remove()
    }

    override fun onIdentityChanging(changing: Boolean) {
        auth.identityChanging = changing
    }

    // 换身份期间账号页已经卸载，失败由窗口提示
    override fun onAddFailure(error: Throwable) = showFailure(FriendlyError.of(error, DesktopStrings.current.actionAddAccount))
    override fun onRemoveFailure(error: Throwable) = showFailure(FriendlyError.of(error, DesktopStrings.current.actionDeleteAccount))

    /** 删掉这个账号在本端的本地缓存（`deleteCache = true` 那一档）。 */
    private suspend fun wipeDesktopCaches(accountId: String) {
        InboxStore.clearAccount(accountId)
        Files.deleteIfExists(File(keyValueStoreRoot(), "${InboxStore.accountStoreName(accountId)}.properties.corrupt").toPath())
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
            AccountPreferences.clearSavedData(accountId, savedIds = runCatching { auth.accountStore.list().map { it.accountId } }.getOrNull())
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

    internal companion object {
        const val LEGACY_SCORE_REPORT_STORE = "score_report"
    }
}

/** 外壳每次组合建一个（与 `DesktopAuth` 同生命周期）：它只持有 `auth` 与那份账号表，自身没有状态。 */
@Composable
internal fun rememberDesktopAccounts(auth: DesktopAuth): DesktopAccounts =
    remember(auth) { DesktopAccounts(auth) }
