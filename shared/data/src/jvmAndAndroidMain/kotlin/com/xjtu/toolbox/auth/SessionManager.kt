// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountVerification
import com.xjtu.toolbox.account.AccountVerifier
import com.xjtu.toolbox.account.freshRsaPublicKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * 顶层会话管家，跟进程走。它自己只管不分账号的事：现在走直连还是网关、有哪些站点、短信验证的弹窗；
 * 账号的一切都在 [AccountSession] 里，切号就是关掉旧的一份、换上新的一份。
 *
 * - 业务层通过 [getSite] 取 [SiteSession]，再用 [SiteSession.executeWithReAuth] 发请求，不直接持有 *Login 对象。
 *   站点会话属于取它时的账号，切号后要重新取。
 * - 同一时刻只有一个短信验证在询问，见 [activeMfaRequest]。
 * - 切换网络不清任何一边的 cookie，切回来可以直接用。
 */
class SessionManager : MfaDialogSource, AccountVerifier {
    // ── 访问方式 ────────────────────────────────────────
    private val _currentAccessMode = MutableStateFlow(AccessMode.NORMAL)
    val currentAccessMode: StateFlow<AccessMode> = _currentAccessMode

    /**
     * 实验开关「校外全部经 WebVPN」，默认关。
     *
     * 关：[SiteSession.mustUseWebVpn] = false 的站点（教务、校园卡、学堂、一网通办……）钉死直连，
     * 校外时 App 同时维持两份统一认证会话（直连一份、网关背后一份）。
     * 开：这些站点也跟随全局模式——校外时全部经网关，整个 App 只剩网关那一份会话；
     * 校内（[AccessMode.NORMAL]）时照旧全部直连。
     */
    @Volatile
    var allSitesViaWebVpn: Boolean = false
        private set

    /**
     * 访问方式是否已判定。默认已定（后台任务的会话由 HeadlessSessions 登录前自己判）；前台冷启动、换了网络时由
     * [unsettleAccessMode] 置为未定，[settleAccessMode] 放行。
     */
    private val accessModeSettled = MutableStateFlow(true)

    // ── 账号会话 ────────────────────────────────────────
    /** 换会话、改凭据、读「现在是哪一份」互斥。 */
    private val accountLock = Any()

    /** 每个账号会话都要有的站点；插件站点另外按需登记在当前会话上。 */
    private val siteFactories = mutableListOf<() -> SiteSession>()

    private val _passwordInvalidated = MutableStateFlow(false)
    private val _passwordInvalidatedSite = MutableStateFlow("")

    @Volatile
    private var session: AccountSession = AccountSession(this, null)

    /** 正在验证的账号用的会话，和 [session] 各登各的；通过后由 [adopt] 接过去。 */
    @Volatile
    private var prepared: AccountSession? = null

    // ── MFA 状态机宿主 ──────────────────────────────────
    val mfaCoordinator = MfaCoordinator()
    override val activeMfaRequest get() = mfaCoordinator.activeMfaRequest
    val awaitingMfaInput get() = mfaCoordinator.awaitingMfaInput
    override fun attachMfaHost() = mfaCoordinator.attachMfaHost()

    /** 换了账号时让宿主丢掉它自己那份与账号绑定的缓存。 */
    @Volatile var onAccountSwitched: (() -> Unit)? = null

    /** 一网通办登录成功后把令牌交给宿主。 */
    @Volatile var onYwtbToken: ((String) -> Unit)? = null

    /**
     * 站点会话眼下属于哪个账号命名空间（`AccountContext.suffixFor(账号)`；null = 还没恢复账号）。
     * 切号时它先于 `AccountContext.activeAccountId` 换掉，调用方据此认出「切号进行到一半」。
     */
    val accountSuffix: String? get() = session.accountSuffix

    fun backend(accessMode: AccessMode): SessionBackend = session.backend(accessMode)

    /** 换了网络后，旧网络上的空闲长连接已经不通，复用会卡到读超时才重试；全部丢掉重建。 */
    fun evictConnections() {
        session.evictConnections()
        prepared?.evictConnections()
        runCatching { com.xjtu.toolbox.network.HttpClients.base.connectionPool.evictAll() }
    }

    /** 开始重新判定校内外：之后跟随全局模式的站点要登录前先等 [settleAccessMode]，钉死直连的站点照常。 */
    fun unsettleAccessMode() {
        accessModeSettled.value = false
    }

    /** 判定结束（落定、失败或被取消都要调），放行等着的站点。 */
    fun settleAccessMode() {
        accessModeSettled.value = true
    }

    /** 跟随全局模式的站点登录前调用：判定还没落定就等一会儿，免得按旧模式去连必然连不上的地址。 */
    internal suspend fun awaitAccessMode() {
        if (accessModeSettled.value) return
        val settled = kotlinx.coroutines.withTimeoutOrNull(ACCESS_MODE_WAIT_MS) { accessModeSettled.first { it } }
        if (settled == null) Log.w(TAG, "access mode still undecided after ${ACCESS_MODE_WAIT_MS}ms, using ${_currentAccessMode.value.key}")
    }

    /**
     * 校内外判定落定时调用。跟随全局模式的站点换到另一条路，钉死直连的不受影响；
     * 两边的 cookie 和站点快照都不清，切回来直接复用。
     */
    fun onNetworkChanged(newMode: AccessMode) {
        val old = _currentAccessMode.value
        if (old != newMode) {
            recordDiagnostic("INFO", "network", "访问模式切换：${old.key} -> ${newMode.key}")
            rebindSites { _currentAccessMode.value = newMode }
        }
        settleAccessMode()
    }

    fun setAllSitesViaWebVpn(enabled: Boolean) {
        if (allSitesViaWebVpn == enabled) return
        recordDiagnostic("INFO", "network", "校外全部经 WebVPN：${if (enabled) "开" else "关"}")
        rebindSites { allSitesViaWebVpn = enabled }
    }

    /** 和换会话互斥：正在建的新会话要么看到改后的模式，要么随后被一起换过去。 */
    private inline fun rebindSites(change: () -> Unit) = synchronized(accountLock) {
        change()
        session.rebindSites()
        prepared?.rebindSites()
    }

    /**
     * 站点是否跟随全局校内外模式。不跟随的站点钉死直连：域名若只在校内可达，校外需要用户自行连接
     * 校园官方 VPN 或回到校园网。打开 [allSitesViaWebVpn] 时全部跟随。
     */
    fun followsAccessMode(site: SiteSession): Boolean = followsCampusNetwork(site.mustUseWebVpn, allSitesViaWebVpn)

    internal fun accessModeFor(site: SiteSession): AccessMode =
        if (followsAccessMode(site)) _currentAccessMode.value else AccessMode.NORMAL

    // ── 站点 ────────────────────────────────────────────

    /** 登记每个账号都要有的站点。切号时各自重新建一份。 */
    fun registerSites(vararg factories: () -> SiteSession) = synchronized(accountLock) {
        siteFactories += factories
        factories.forEach { session.register(it()) }
    }

    /** 只在当前账号的会话里登记 [site]，切号后要重新登记（插件站点）。 */
    fun <T : SiteSession> register(site: T): T {
        synchronized(accountLock) { session.register(site) }
        return site
    }

    fun getSite(siteKey: String): SiteSession = getSiteOrNull(siteKey) ?: error("SiteSession[$siteKey] not registered")

    fun getSiteOrNull(siteKey: String): SiteSession? = session.site(siteKey)

    /** 当前注册的站点 key 快照；插件站点回收时对照用。 */
    fun registeredSiteKeys(): Set<String> = session.siteKeys()

    /**
     * 注销站点并清掉它在当前账号两条路上的会话快照（插件站点停用/卸载时用，#631；内置站点常驻不注销）。
     * 其它账号命名空间里的快照由调用方经 [SessionBackend.removeSnapshots] 清。
     */
    fun unregister(siteKey: String) {
        if (session.unregister(siteKey)) recordDiagnostic("INFO", siteKey, "站点已注销，会话快照已清除")
    }

    val activeSiteCount: Int get() = session.activeSiteCount

    /** 会话诊断：走 `:core` 的跨端日志门面（Android 仍落到 logcat 的 [TAG]，桌面落到标准输出）。 */
    fun recordDiagnostic(level: String, siteKey: String, message: String) {
        val line = "[$siteKey] ${message.take(240)}"
        AuthTrace.write(level, line)
        when (level) {
            "ERROR" -> Log.e(TAG, line)
            "WARN" -> Log.w(TAG, line)
            "DEBUG" -> Log.d(TAG, line)
            else -> Log.i(TAG, line)
        }
    }

    // ── 凭据 ────────────────────────────────────────────
    val credentials: Pair<String, String>? get() = session.credentials
    var accountType: XJTULogin.AccountType
        get() = session.accountType
        set(value) { session.accountType = value }
    var fpVisitorId: String?
        get() = session.fpVisitorId
        set(value) { session.fpVisitorId = value }
    var cachedRsaKey: String?
        get() = session.cachedRsaKey
        set(value) { session.cachedRsaKey = value }

    /**
     * [userConfirmed]：用户在登录界面亲手确认过这组密码（哪怕和原来一样）。这时也解除熔断，让它去统一认证实际验一次——
     * 被拒了会再熔断；不解除的话，熔断后用户只能杀进程或切号。后台恢复会话时传 false，只有凭据真变了才解除。
     * 放不放行由 [CasGate.confirmByUser] 定，各端一样：刚确认过又被拒的同一组不再放行。
     *
     * 换了密码不必去动「拒过」名单：名单按密码认，新密码本来就不在里面。
     *
     * @return 这组密码能不能去统一认证验；[userConfirmed] 为 false 时恒为 true。
     */
    fun setCredentials(username: String, password: String, userConfirmed: Boolean = false): Boolean {
        // 在锁外问：第一次要打开加密存储
        val released = !userConfirmed || CasGate.confirmByUser(username, password)
        synchronized(accountLock) {
            val old = session.credentials
            session.credentials = username to password
            if ((userConfirmed && released) || (old != null && old != session.credentials)) session.logins.liftRejection()
        }
        return released
    }

    /** 退出登录：当前账号的密码、cookie 和站点快照都清掉。 */
    fun clearCredentials() = session.clearAuth()

    // ── 密码全局失效 ─────────────────────────────────────

    /** 密码已失效熔断：统一认证明确拒了密码后，换密码或用户亲手确认之前不再自动登录。界面只读这一份。 */
    val passwordInvalidated: StateFlow<Boolean> get() = _passwordInvalidated

    /** 触发熔断的站点名。 */
    val passwordInvalidatedSite: StateFlow<String> get() = _passwordInvalidatedSite

    /** 已经换掉的账号晚到的结果不算。 */
    internal fun publishPasswordRejection(owner: AccountSession): Unit = synchronized(accountLock) {
        if (owner === session) {
            val siteName = owner.logins.passwordRejectedBy
            _passwordInvalidatedSite.value = siteName.orEmpty()
            _passwordInvalidated.value = siteName != null
        }
    }

    /** 只有当前账号的令牌交给宿主：登完时可能已经切了账号，也可能是还在验证的账号。 */
    internal fun publishYwtbToken(owner: AccountSession, token: String) = synchronized(accountLock) {
        if (owner === session) onYwtbToken?.invoke(token)
    }

    /** 站点登录自己会记失败冷却；这两个给测试摆场景用。 */
    fun reportLoginFailure(siteKey: String) = session.logins.failed(siteKey, siteKey, IOException("login failed"))
    fun clearLoginFailure(siteKey: String) = session.logins.succeeded(siteKey)

    // ── 网关与预热 ───────────────────────────────────────

    /**
     * 网关自己的登录，浏览器等不经站点会话的访问前调用；站点登录时会自己过这一步。
     *
     * @param foreground 用户在等（后台静默刷新传 false），在 [LoginGate] 上排在后台前面。
     */
    @Throws(IOException::class, PasswordInvalidatedException::class)
    suspend fun ensureWebVpnLogin(foreground: Boolean = true) {
        val owner = session
        owner.logins.whileOpen(GatewayLogin.NAME) { owner.gateway.ensure(foreground) }
    }

    /** 网关登着时它的客户端，否则 null。 */
    val webVpnClientOrNull: okhttp3.OkHttpClient?
        get() = session.takeIf { it.gateway.isReady }?.backend(AccessMode.WEBVPN)?.client

    /** 切过网络：网关会话下次用之前重新确认。 */
    fun markWebVpnStale() = session.gateway.expire()

    /**
     * 在用户点开之前，把 [siteKeys]（最近常用的几个站点）确认好：从快照恢复并探活，必要时免密登录，
     * 点开时直接命中免检窗口。校外时也把网关续上。首页刷新每轮先调一次（冷启动、回前台、
     * 切网都会触发），保活循环定期再调，让服务端会话别因闲置被回收。
     *
     * 只走静默路径：后台优先级、撞到短信验证就放弃。这一边从没登录过（直连没有 TGC、经网关没有
     * 网关票据）就不碰，不在后台替用户首次登录；登录过而统一认证也过期了，照常补登一次。
     * 失败静默吞掉，最多回到「点开时再登」。统一认证要短信验证时整轮停下，后面的站点一样过不去。
     */
    suspend fun warmUp(siteKeys: List<String>) = withContext(Dispatchers.IO) {
        val owner = session
        if (owner.credentials == null || _passwordInvalidated.value) return@withContext
        for (key in siteKeys) {
            val site = owner.site(key) ?: continue
            if (followsAccessMode(site)) awaitAccessMode()
            if (!owner.hasSessionHint(site)) continue
            try {
                site.ensureLogin(silent = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: MfaRequiredException) {
                Log.d(TAG, "warm-up stopped at $key: ${e.message}")
                return@withContext
            } catch (e: AccountSwitchedException) {
                return@withContext
            } catch (e: Exception) {
                Log.d(TAG, "warm-up skipped $key: ${e.message}")
            }
        }
        // 常用站点可能都能直连，校外时就没人碰网关；闲置过期后，第一次开经网关的站点得先重登它
        awaitAccessMode()
        if (_currentAccessMode.value == AccessMode.WEBVPN && owner.backend(AccessMode.WEBVPN).hasGatewayTicket()) {
            try {
                owner.logins.whileOpen(GatewayLogin.NAME) { owner.gateway.ensure(foreground = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "warm-up skipped webvpn: ${e.message}")
            }
        }
    }

    // ── 换账号 ──────────────────────────────────────────

    /**
     * 换成 [accountSuffix] 这个命名空间的会话（形如 "_学号"，由 [AccountContext.suffixFor] 派生），原来那份关掉。
     * 落盘的 cookie 和快照不清，切回来时复用。凭据、指纹、公钥由调用方随后填进新会话。
     */
    fun reconfigureForAccount(accountSuffix: String) {
        val old = synchronized(accountLock) {
            advanceSwitchEpoch()
            val previous = session
            session = newSession(accountSuffix)
            _passwordInvalidated.value = false
            _passwordInvalidatedSite.value = ""
            previous
        }
        old.close()
        // 挂着的短信验证是旧账号的：验证码发到了旧账号手机上，填了也只会登进旧账号。
        // 先关会话再撤，等着的登录才会报「账号已切换」而不是「取消了验证」
        activeMfaRequest.value?.cancel()
        // 真换了账号才让宿主丢掉与账号绑定的缓存；冷启动从匿名恢复到当前账号不算
        if (old.accountSuffix != null && old.accountSuffix != accountSuffix) onAccountSwitched?.invoke()
        recordDiagnostic("INFO", "account", "SessionManager reconfigured for suffix=$accountSuffix")
    }

    /**
     * 回到未登录（匿名）命名空间，并清空它。匿名罐里若留着 TGC，
     * 下一个在「我的」页登录的人会经 SSO 直接复用上一个人的会话。
     */
    fun reconfigureForAnonymous() {
        reconfigureForAccount(ANONYMOUS_SUFFIX)
        session.clearAuth()
    }

    private fun newSession(accountSuffix: String): AccountSession {
        val created = AccountSession(this, accountSuffix)
        siteFactories.forEach { created.register(it()) }
        return created
    }

    // ── 验证账号 ────────────────────────────────────────

    /** 教务登上就算账号密码有效：它校外也能直连。只在校内可达的站点不能当判据。 */
    override suspend fun verify(account: Account, withYwtb: Boolean): AccountVerification {
        val candidate = withContext(Dispatchers.IO) {
            synchronized(accountLock) { newSession(VERIFYING_SUFFIX).also { prepared = it } }
                .also { it.clearAuth() } // 上次验证到一半进程就没了的话，会留下别人的登录状态
        }
        candidate.credentials = account.accountId to account.password
        candidate.accountType = account.accountType.toXjtuLoginAccountType()
        candidate.fpVisitorId = account.fpVisitorId
        candidate.cachedRsaKey = account.freshRsaPublicKey(System.currentTimeMillis())
        suspend fun login(type: LoginType) {
            val site = candidate.site(type.siteKey()) ?: error("SiteSession[${type.siteKey()}] not registered")
            site.ensureLogin(userInitiated = true)
        }
        login(LoginType.JWXT)
        if (withYwtb) warmUpYwtb { login(LoginType.YWTB) }
        return AccountVerification(fpVisitorId = candidate.fpVisitorId, rsaPublicKey = candidate.cachedRsaKey)
    }

    /** 同一个账号重新登录时不换会话，开着的页面接着用。 */
    override fun adopt(account: Account) {
        val verified = checkNotNull(synchronized(accountLock) { prepared.also { prepared = null } })
        verified.close() // 先停下，搬的时候不会再有请求往里写
        val suffix = AccountContext.suffixFor(account.accountId)
        if (accountSuffix != suffix) reconfigureForAccount(suffix)
        val token = verified.site(YwtbSession.SITE_KEY)?.localToken?.get("id_token")
        session.takeOver(verified)
        token?.let { publishYwtbToken(session, it) }
    }

    override fun discard() {
        val dropped = synchronized(accountLock) { prepared.also { prepared = null } } ?: return
        dropped.close()
        dropped.clearAuth()
    }

    companion object {
        /** 切号代数加一。锁 [AccountContext]：通知发布方在同一把锁里核对代数再发，核对通过到发完之间切号插不进来。 */
        fun advanceSwitchEpoch() = synchronized(AccountContext) { AccountContext.advanceSwitchEpoch() }

        /**
         * 本进程当前在用的会话管家。
         *
         * 后台任务（WorkManager）拿它复用前台已经建好的会话，而不是另起一个——两份各登各的，
         * 会互相覆盖对方写下的登录态，表现为「后台跑完一轮之后前台要重登」。App 进程已死时这里是 null，
         * 由后台任务自己按当前账号建一个临时的（见 `HeadlessSessions`）。
         */
        @Volatile
        var active: SessionManager? = null

        private const val TAG = "SessionManager"

        /** 未登录时会话所在命名空间。 */
        const val ANONYMOUS_SUFFIX = "_default"

        /** 验证账号时会话所在命名空间，用完即清。 */
        private const val VERIFYING_SUFFIX = "_verifying"

        /** 每轮预热几个常用站点（[warmUp]）。 */
        const val WARM_SITES = 4

        /** 等校内外判定的上限。判定一般 1 秒内落定；卡住时按当前模式继续，交给失败自愈。 */
        private const val ACCESS_MODE_WAIT_MS = 15_000L
    }
}
