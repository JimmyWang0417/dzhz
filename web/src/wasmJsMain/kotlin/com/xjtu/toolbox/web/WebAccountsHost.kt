package com.xjtu.toolbox.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import com.xjtu.toolbox.account.AccountManagerScreen
import com.xjtu.toolbox.core.net.ApiMode
import com.xjtu.toolbox.demo.DemoAccountSettings
import com.xjtu.toolbox.demo.accounts
import io.ktor.client.HttpClient
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountsController
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.core.net.CampusAccountsApi
import com.xjtu.toolbox.core.net.ServeAccounts
import com.xjtu.toolbox.core.net.ServeAccountsWrite
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.UserFacingFailure
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.schedule.scheduleDiffStore
import com.xjtu.toolbox.web.l10n.WebStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 账号管理（`AppRoute.Accounts`）在浏览器这一端的宿主（`/api/accounts`）。 */
internal class WebAccountsController(private val api: CampusAccountsApi) : AccountsController {

    /** 首次加载中（屏上那张加载态）。 */
    var loading by mutableStateOf(true)
        private set

    /** 取数失败时的中文短句（`FriendlyError` 给的），`null` = 没失败。 */
    var errorMessage by mutableStateOf<String?>(null)
        private set

    /** serve 这一侧的当前账号（打码 id）；`null` = 没登录。屏按它高亮那一行。 */
    var activeAccountId by mutableStateOf<String?>(null)
        private set

    /** 服务端答的能力开关；加载完成前按只读。 */
    var readOnly by mutableStateOf(true)
        private set

    /** 刚删掉当前账号、serve 已退出登录：页顶提示去切换。 */
    private var loggedOutAfterDelete by mutableStateOf(false)

    // 同一客户端的读取和修改共用一把锁，旧响应无法覆盖随后提交的账号快照。
    private val requests = Mutex()

    private var rows by mutableStateOf<List<Account>>(emptyList())

    /** 打一次 `GET /api/accounts`。幂等，屏可在重试时反复调。 */
    suspend fun load() = requests.withLock {
        loading = true
        errorMessage = null
        try {
            val previous = activeAccountId
            applySnapshot(api.accounts())
            if (previous != null && previous != activeAccountId) clearServeAccountCaches()
            loggedOutAfterDelete = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            errorMessage = FriendlyError.of(e, WebStrings.current.accountsLoadAction)
            rows = emptyList()
            activeAccountId = null
        } finally {
            loading = false
        }
    }

    /** 已加载的那一份（共享屏是**同步**读它：先 `load()`，再组合这一屏）。 */
    override fun accountList(): List<Account> = rows

    override suspend fun switchTo(accountId: String): Account? = requests.withLock {
        loggedOutAfterDelete = false
        val previous = activeAccountId
        if (readOnly) {
            applySnapshot(api.accounts())
            if (previous == null || activeAccountId != previous) clearServeAccountCaches()
            if (readOnly) {
                // 明文 Serve 只能回到服务端当前账号，必须先确认它仍是目标。
                if (accountId != activeAccountId) ensureWritable()
                return@withLock rows.firstOrNull { it.accountId == accountId }
            }
        }
        val result = requireOk(api.switchAccount(accountId), WebStrings.current.accountsSwitchAction)
        val snapshot = result.snapshot
        // 写操作已经成功。缺少快照时先清缓存，补读失败也不会留下旧课表。
        if (result.changed || previous != accountId || snapshot == null) clearServeAccountCaches()
        applySnapshot(snapshot ?: api.accounts())
        if (activeAccountId != accountId) {
            clearServeAccountCaches()
            throw WebAccountsNotWritable(WebStrings.current.accountsChangedRetry)
        }
        rows.firstOrNull { it.accountId == accountId }
    }

    override suspend fun addAccount(
        username: String,
        password: String,
        accountType: AccountType,
    ): Result<Account> = requests.withLock {
        addAccountLocked(username, password, accountType)
    }

    private suspend fun addAccountLocked(username: String, password: String, accountType: AccountType): Result<Account> = try {
        ensureWritable()
        loggedOutAfterDelete = false
        // activate=true：与安卓 / 桌面「添加后切过去」一致。serve 不探活。
        val result = requireOk(api.addAccount(username, password, accountType, activate = true), WebStrings.current.accountsAddAction)
        result.snapshot?.let(::applySnapshot)
        clearServeAccountCaches()
        // 投影里没有密码：返回的 Account.password 保持空串，避免进入 UI 状态或 toString。
        val added = rows.firstOrNull { it.accountId == activeAccountId } ?: rows.lastOrNull()
            ?: Account(accountId = "", accountType = accountType)
        Result.success(added)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e.toUserFacing(WebStrings.current.accountsAddAction))
    }

    override suspend fun updatePassword(accountId: String, newPassword: String): Unit = requests.withLock {
        ensureWritable()
        val result = requireOk(api.updatePassword(accountId, newPassword), WebStrings.current.accountsUpdatePasswordAction)
        result.snapshot?.let(::applySnapshot)
    }

    override suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean = requests.withLock {
        ensureWritable()
        val wasActive = accountId == activeAccountId
        // serve 一律清会话缓存；[deleteCache] 这一端没有本机课表缓存可清。
        val result = requireOk(api.deleteAccount(accountId, confirm = true), WebStrings.current.accountsDeleteAction)
        result.snapshot?.let(::applySnapshot)
        // 与 serve 一致：删的是当前账号 ⇒ 退出登录，不自动切到下一条，页顶请用户再切。
        loggedOutAfterDelete = wasActive && activeAccountId == null
        if (wasActive) clearServeAccountCaches()
        com.xjtu.toolbox.venue.VenueOrderCache.invalidate(accountId)
        true
    }

    /** 页顶那一行说明（随服务端的能力开关走；可写且未刚退出时不显示）。 */
    fun gapNote(): String = when {
        readOnly -> WebStrings.current.accountsHttpsRequired
        loggedOutAfterDelete -> WebStrings.current.accountsDeletedLoggedOut
        else -> ""
    }

    private fun applySnapshot(snapshot: ServeAccounts) {
        readOnly = snapshot.readOnly
        // 打码后的 id 就是句柄（也是屏上的显示名）。密码不投影，保持空串。
        rows = snapshot.accounts.map {
            Account(
                accountId = it.id,
                accountType = it.accountType,
                lastUsedAt = it.lastUsedAt ?: 0L,
            )
        }
        activeAccountId = snapshot.accounts.firstOrNull { it.active }?.id
    }

    /** 明文形态下不发写请求，避免密码走在 HTTP 上。 */
    private fun ensureWritable() {
        if (readOnly) throw WebAccountsNotWritable(HTTPS_REQUIRED_HINT)
    }

    private fun requireOk(result: ServeAccountsWrite, action: String): ServeAccountsWrite {
        if (!result.ok) {
            val message = result.message.trim().ifBlank { WebStrings.current.accountsActionFailed(action) }
            throw WebAccountsNotWritable(message)
        }
        return result
    }

    private fun Throwable.toUserFacing(action: String): Throwable =
        if (this is WebAccountsNotWritable) this
        else WebAccountsNotWritable(FriendlyError.of(this, action))
}

/**
 * serve 那边换了人（登录、登出、切号、换后端）就加一：首页据此立刻重拉收纳，不等到期。
 */
internal var serveIdentityGeneration by mutableIntStateOf(0)
    private set

/**
 * 网页端的课表缓存、调课比对和收纳都不分账号（浏览器里只有一份），换人时整份丢掉，免得下一个人先看到上一个人的。
 * 自建日程用独立存储，不在此列。
 */
internal fun clearServeAccountCaches() {
    runCatching { keyValueStore(WebScheduleHost.SCHEDULE_CACHE_STORE).clear() }
    runCatching { scheduleDiffStore().clear() }
    runCatching { InboxStore.clearAccount(AccountContext.activeAccountId) }
    // 付款码勾的加餐券：留着会把上一个人的勾选同步到新账号
    runCatching { keyValueStore("payment_code" + AccountContext.safeSuffix()).clear() }
    serveIdentityGeneration++
    notifyScheduleTabs()
}

/** 「这一端这次写动作做不到」：实现 [UserFacingFailure] 让 `FriendlyError` 把文案原样交给 toast。 */
private class WebAccountsNotWritable(message: String) : IllegalStateException(message), UserFacingFailure

private val HTTPS_REQUIRED_HINT: String
    get() = WebStrings.current.accountsHttpsRequired

internal class WebAccountPages(
    val real: WebAccountsController?,
    private val options: DemoAccountSettings,
    private val authorized: Boolean,
    val retryLoad: () -> Unit,
) {
    val available get() = real?.takeIf { authorized && it.errorMessage == null }
    val retry get() = retryLoad.takeIf { authorized && real?.errorMessage != null }
    val notice get() = real?.takeIf { authorized }?.let {
        it.errorMessage ?: if (it.loading) WebStrings.current.accountsLoadingReal else it.gapNote().takeIf(String::isNotBlank)
    }

    @Composable
    fun Content(onBack: () -> Unit, onOpenSettings: () -> Unit, selection: DemoAccountSettings = options) {
        val accounts = available
        val writable = !selection.demo && accounts?.readOnly == false
        AccountManagerScreen(
            remember(selection, accounts) { selection.accounts(accounts) },
            if (selection.demo) com.xjtu.toolbox.account.DEMO_ACCOUNT_ID else accounts?.activeAccountId,
            canAddAccount = writable, canManageRealAccounts = writable, onOpenSettings = onOpenSettings,
            accountsRevision = options.added to accounts?.accountList(), notice = notice, onRetryNotice = retry, onBack = onBack)
    }
}

@Composable
internal fun rememberWebAccounts(
    client: HttpClient, mode: ApiMode?, options: DemoAccountSettings,
    authorized: Boolean, load: Boolean,
): WebAccountPages {
    val real = remember(client, mode) {
        if (mode == ApiMode.SERVE) WebAccountsController(CampusAccountsApi(client, API_BASE, mode)) else null
    }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(real, load, authorized, attempt) {
        if (authorized && load) real?.load()
    }
    return WebAccountPages(real, options, authorized) { attempt++ }
}
