package com.xjtu.toolbox.campus

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountsController
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaDialogSource
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.auth.channel
import com.xjtu.toolbox.auth.helloProfile
import com.xjtu.toolbox.auth.webVpnAesCfb128
import com.xjtu.toolbox.community.GithubAuthClient
import com.xjtu.toolbox.community.communityClient
import com.xjtu.toolbox.feedback.publicFeedbackClient
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow

/** 网址与 WebVPN 网址互转。 */
val iosWebVpn: WebVpnCodec = CampusWebVpnCodec(::webVpnAesCfb128)

/** 账号表此刻的样子。[active] 与 [accounts] 不带密码。 */
data class IosAccountState(
    val active: Account?,
    val accounts: List<Account>,
    /** 换一次账号加一，用来判断手上的东西是不是上一个账号留下的。 */
    val epoch: Long,
    /** 钥匙串读过一遍没有；没读完之前不画登录页，免得闪一下。 */
    val ready: Boolean,
    /** 钥匙串暂时读不到（手机重启后还没解锁过）。 */
    val unavailable: Boolean,
    /** 会话已经换好，可以取数。 */
    val committed: Boolean,
)

/**
 * 手机直连学校的账号表，整个 App 一份。
 *
 * 登录只在用户点的时候发一次，失败就停在那里等用户再点，绝不自动重试：连着输错学校会锁账号。
 */
class IosAccounts(
    /** 清内置浏览器里的 Cookie 与网页数据。换账号、退出时调用，不保证在主线程。 */
    clearBrowser: () -> Unit,
    /** 换成另一个账号之前调用：撤掉上一个账号排好的提醒、小组件数据等。 */
    onOwnerChanged: () -> Unit,
    /** 真正开始删账号之前调用。同步记录要赶在任何数据被清之前作废，否则删到一半失败，下次同步会把少掉的从云端也删掉。 */
    private val beforeRemove: () -> Unit,
    /** 删除账号时清它留在本机的数据。 */
    deleteData: suspend (accountId: String) -> Unit,
) : AccountsController {
    internal val ktor: KtorAccounts

    init {
        // 社区、反馈、公告走的都是不带学校 Cookie 的公共连接，用之前要先放好
        communityClient = GithubAuthClient(IosPublicHttp.client.engine)
        publicFeedbackClient = IosPublicHttp.client
        // 被拒的密码、待短信验证和登录退避，重启后接着算
        CasGate.persistIn { secureKeyValueStore(CasGate.STORE_NAME) }
        ktor = KtorAccounts(
            clearBrowser = clearBrowser,
            clearMemory = {},
            deleteData = deleteData,
            vpn = iosWebVpn,
            onOwnerChanged = onOwnerChanged,
        )
    }

    val mfa: MfaDialogSource get() = ktor.mfa

    /** 验证码弹窗开着、正在等用户输。 */
    val awaitingMfaInput: StateFlow<Boolean> get() = ktor.mfa.awaitingMfaInput

    val changes: Flow<IosAccountState> =
        combine(ktor.state, ktor.committedEpoch) { _, _ -> current() }.distinctUntilChanged()

    fun current(): IosAccountState = ktor.state.value.let {
        IosAccountState(
            active = it.active,
            accounts = it.accounts,
            epoch = it.epoch,
            ready = it.ready,
            unavailable = it.unavailable,
            committed = it.active != null && ktor.committedEpoch.value == it.epoch,
        )
    }

    /** 从钥匙串读账号；读不到时停在 [IosAccountState.unavailable]，可以再调一次重试。 */
    suspend fun restore() = ktor.restore()

    /** 登录一次。验证码弹窗走 [mfa]；失败抛异常。 */
    suspend fun login(username: String, password: String, type: AccountType) {
        ktor.login(username, password, type)
    }

    /** 退出当前账号。账号仍留在本机，可以在账号管理里切回或删除。 */
    suspend fun logout() {
        ktor.logout()
    }

    /** 设置里改了「连接方式」之后调用，换一份会话。 */
    suspend fun applyNetworkMode() = ktor.applyNetworkMode()

    /** 系统默认网络变化时调用，含断网和在线网络之间的切换。探测在共享层异步执行。 */
    fun onNetworkChanged(online: Boolean, enabled: () -> Boolean = { true }) =
        ktor.onNetworkChanged(online, enabled)

    /** 当前账号的会话；没登录或账号正在切换时是 null。 */
    fun session(state: IosAccountState = current()): IosCampusSession? {
        val account = state.active?.takeIf { state.committed && !state.unavailable } ?: return null
        val campus = ktor.sessionFor(state.epoch, account.accountId) ?: return null
        return IosCampusSession(ktor, campus, state.epoch, account.accountId, account.accountType)
    }

    override fun accountList(): List<Account> = ktor.accountList()
    override suspend fun switchTo(accountId: String): Account? = ktor.switchTo(accountId)
    override suspend fun addAccount(username: String, password: String, accountType: AccountType): Result<Account> =
        ktor.addAccount(username, password, accountType)
    override suspend fun updatePassword(accountId: String, newPassword: String) = ktor.updatePassword(accountId, newPassword)
    override suspend fun removeAccount(accountId: String, deleteCache: Boolean): Boolean =
        keepGoing.async {
            beforeRemove()
            ktor.removeAccount(accountId, deleteCache)
        }.await()

    private companion object {
        /** 删当前账号会先把主界面拆掉，发起的那一页也没了；挂在页面上会删到一半被取消。 */
        val keepGoing = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

/**
 * 某个账号的一份会话。各功能的数据源是它的扩展函数，按领域分在同目录的几个文件里。
 * 换账号或换连接方式后这一份就作废：[isCurrent] 变 false，还没回来的请求抛 [AccountSwitchedException] 或取消。
 */
class IosCampusSession internal constructor(
    internal val accounts: KtorAccounts,
    internal val campus: CampusSession,
    val epoch: Long,
    val accountId: String,
    val accountType: AccountType,
) {
    fun isCurrent(): Boolean = accounts.ownsSession(epoch, accountId)

    /** 写本机数据、发提醒之前用它包一层：账号已经换了就不执行。 */
    fun publishIfCurrent(block: () -> Unit) {
        accounts.withIdentityLock { if (isCurrent()) block() }
    }

    /** 这个站点已经登过了，进页面不用再等。 */
    fun isSiteReady(type: LoginType): Boolean = accounts.isSiteReady(epoch, type)

    /** 几分钟内刚验证过，不用再探。 */
    fun recentlyValidated(type: LoginType): Boolean = accounts.recentlyValidated(epoch, type)

    /** 登一次站点，可能弹短信验证码。只在用户打开页面或点「重试」时调用。 */
    suspend fun login(type: LoginType): SiteLoginGateResult = siteLogin(type).await()

    /** 同 [login]，交出正在跑的那一份：已经在登这个站点时接上它，不另发一次。页面走了也会跑完。 */
    fun siteLogin(type: LoginType): Deferred<SiteLoginGateResult> = accounts.siteLogin(epoch, accountId, type)

    /** 静默登一次，要短信验证就抛错，不弹窗。 */
    suspend fun loginSilently(type: LoginType) = call { it.loginSite(type, interactive = false) }

    /** 静默登好 [type] 再交出它的通道，之后会话失效也只静默重登；要短信验证就抛错，不弹窗。 */
    suspend fun silentSite(type: LoginType): SiteChannel {
        loginSilently(type)
        return campus.channel(type, interactive = false)
    }

    /** 这个站点每登成一次加一。 */
    fun loginEpoch(type: LoginType): Long = campus.loginEpoch(type)

    /** 后台静默取数之前先问它：密码被拒过或在冷却期就不碰学校。 */
    fun canRefreshSilently(): Boolean = accounts.canRefreshSilently(epoch, accountId)

    /** 「我的」里的姓名、学院等；只读内存里上次取到的。 */
    fun cachedProfile(): HelloProfile? = campus.cachedHello.value

    val profile: Flow<HelloProfile?> get() = campus.cachedHello

    suspend fun refreshProfile(): HelloProfile = call { it.helloProfile() }

    /** 更新昵称与本科 / 研究生身份，失败不吭声。 */
    suspend fun refreshIdentity() = accounts.refreshProfile(epoch)

    /** 在账号没变的前提下用会话取数，回来时再核一次账号。 */
    internal suspend fun <T> call(block: suspend (CampusSession) -> T): T =
        accounts.withAccount(epoch, block)

    override fun equals(other: Any?): Boolean = other is IosCampusSession && other.campus === campus && other.epoch == epoch

    override fun hashCode(): Int = epoch.hashCode()
}

/** 当前激活账号的本机数据后缀；没登录时是 "default"。 */
fun iosAccountSuffix(accountId: String?): String = AccountContext.suffixFor(accountId)
