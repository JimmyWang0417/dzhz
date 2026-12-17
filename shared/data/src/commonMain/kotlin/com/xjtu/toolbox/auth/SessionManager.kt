package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * MFA 询问上下文。UI 层观察 [SessionManager.activeMfaRequest] 弹窗，
 * 用户输入验证码后调用 [submit]，取消则调用 [cancel]。验证码被服务端拒绝时 [rejections] 递增，弹窗保留让用户重输。
 */
class MfaRequest(
    val siteKey: String,
    val siteName: String,
    val mfaContext: MFAContext,
) {
    private val codes = Channel<String?>(Channel.CONFLATED)
    private val _rejections = MutableStateFlow(0)
    val rejections: StateFlow<Int> = _rejections

    fun submit(code: String): Boolean = codes.trySend(code).isSuccess
    fun cancel(): Boolean = codes.trySend(null).isSuccess
    internal suspend fun awaitCode(): String? = codes.receive()
    internal fun reject() { _rejections.value++ }
}

/**
 * 顶层会话管家。维护两个 [SessionBackend]、注册所有 [SiteSession]，
 * 统一处理 access mode 切换、凭据存储、密码失效熔断、MFA 状态机宿主。
 *
 * 设计约束：
 * - 业务层不直接持有 *Login 对象。业务通过 [getSite] 取 [SiteSession]，
 *   再用 [SiteSession.executeWithReAuth] 发起请求。
 * - MFA 流程串行化：[activeMfaRequest] 是 StateFlow，同一时刻只可能有一个 MFA 询问处于挂起。
 * - 网络切换不破坏对端 cookies，仅切换 active mode 指针。
 */
class SessionManager {

    private val backendsLock = Any()

    @Volatile
    private var backends: Map<AccessMode, SessionBackend> = buildBackends(null)

    /** 当前 backends 所属账号命名空间；null 为启动时的默认（匿名）。 */
    @Volatile private var backendSuffix: String? = null

    /**
     * 站点会话眼下属于哪个账号命名空间（`AccountContext.suffixFor(账号)`；null = 匿名）。
     * 切号时它先于 `AccountContext.activeAccountId` 换掉，调用方据此认出「切号进行到一半」。
     */
    val accountSuffix: String? get() = backendSuffix

    private fun buildBackends(accountSuffix: String?): Map<AccessMode, SessionBackend> =
        AccessMode.entries.associateWith { SessionBackend.create(it, accountSuffix ?: ANONYMOUS_SUFFIX) }

    fun backend(accessMode: AccessMode): SessionBackend = backends.getValue(accessMode)

    private val _currentAccessMode = MutableStateFlow(AccessMode.NORMAL)
    val currentAccessMode: StateFlow<AccessMode> = _currentAccessMode

    /** 换了网络后，旧网络上的空闲长连接已经不通，复用会卡到读超时才重试；全部丢掉重建。 */
    fun evictConnections() {
        synchronized(backendsLock) { backends.values.forEach { runCatching { it.client.connectionPool.evictAll() } } }
        runCatching { com.xjtu.toolbox.network.HttpClients.base.connectionPool.evictAll() }
    }

    /**
     * 访问方式是否已判定。默认已定（后台任务的会话由 HeadlessSessions 登录前自己判）；前台冷启动、换了网络时由
     * [unsettleAccessMode] 置为未定，[settleAccessMode] 放行。
     */
    private val accessModeSettled = MutableStateFlow(true)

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
     * 校内外判定落定时调用。只切换 active mode，跟随全局模式的站点换绑到另一边的 backend；
     * 两边的 cookie 和站点快照都不清，切回来直接复用。钉死直连的站点不受影响。
     */
    fun onNetworkChanged(newMode: AccessMode) {
        val old = _currentAccessMode.value
        if (old != newMode) {
            Log.i(TAG, "AccessMode changed: ${old.key} -> ${newMode.key}")
            recordDiagnostic("INFO", "network", "访问模式切换：${old.key} -> ${newMode.key}")
            _currentAccessMode.value = newMode
            // 与 register 同锁：换绑遍历不能漏掉正在注册的站点，也不与「bind + 入表」交错
            synchronized(sitesLock) { sites.values.forEach { it.bind(backendFor(it)) } }
        }
        settleAccessMode()
    }

    private val sites: MutableMap<String, SiteSession> = ConcurrentHashMap()

    /**
     * 站点表结构变更与重绑遍历的互斥（CodeRabbit 八轮）：[register] 的「bind + 入表」必须在
     * 同一临界区完成，[reconfigureForAccount] 的重绑遍历也持这把锁。否则「bind 到账号 A 的
     * backend」与「入表」之间插进一次切号，重绑遍历看不到这个站点，它就一直绑着旧账号的
     * backend——之后请求会拿新账号凭据配上旧账号的 Cookie 仓库。
     */
    private val sitesLock = Any()

    fun <T : SiteSession> register(site: T): T {
        site.manager = this
        synchronized(sitesLock) {
            site.bind(backendFor(site))
            sites[site.siteKey] = site
        }
        return site
    }

    /**
     * 实验开关「校外全部经 WebVPN」，默认关。
     *
     * 关：[SiteSession.mustUseWebVpn] = false 的站点（教务、校园卡、学堂、一网通办……）钉死直连，
     * 校外时 App 同时维持两份统一认证会话（直连一份、网关背后一份）。
     * 开：这些站点也跟随全局模式——校外时全部绑到 WEBVPN backend，整个 App 只剩网关那一份会话；
     * 校内（[AccessMode.NORMAL]）时照旧全部直连。
     *
     * 由宿主按设置项注入（启动时、设置改动时），改动即重绑所有站点；两边的 cookie 与站点快照都不清，
     * 关掉后切回直连 backend 直接复用原来的会话。
     */
    @Volatile
    var allSitesViaWebVpn: Boolean = false
        private set

    fun setAllSitesViaWebVpn(enabled: Boolean) {
        if (allSitesViaWebVpn == enabled) return
        allSitesViaWebVpn = enabled
        recordDiagnostic("INFO", "network", "校外全部经 WebVPN：${if (enabled) "开" else "关"}")
        // 与 register / onNetworkChanged 同锁：重绑遍历不能漏掉正在注册的站点
        synchronized(sitesLock) { sites.values.forEach { it.bind(backendFor(it)) } }
    }

    /**
     * 站点是否跟随全局校内外模式。不跟随的站点被锁定在 [AccessMode.NORMAL]（直连原域名），
     * 不会切到 WEBVPN：这类站点若域名当前仍仅限校内网络可达，校外需要用户自行连接校园官方 VPN
     * 或回到校园网——App 内置的 WebVPN 代理对它们不生效。打开 [allSitesViaWebVpn] 时全部跟随。
     */
    fun followsAccessMode(site: SiteSession): Boolean = site.mustUseWebVpn || allSitesViaWebVpn

    private fun backendFor(site: SiteSession): SessionBackend {
        val mode = if (!followsAccessMode(site)) AccessMode.NORMAL else _currentAccessMode.value
        return backends.getValue(mode)
    }

    fun getSite(siteKey: String): SiteSession =
        sites[siteKey] ?: error("SiteSession[$siteKey] not registered")

    fun getSiteOrNull(siteKey: String): SiteSession? = sites[siteKey]

    /** 当前注册的站点 key 快照；插件站点回收时对照用。 */
    fun registeredSiteKeys(): Set<String> = sites.keys.toSet()

    /**
     * 注销站点并清掉它在当前账号两个 backend 上的会话快照（插件站点停用/卸载时用，#631；
     * 内置站点常驻不注销）。其它账号命名空间里的快照由调用方经 [SessionBackend.removeSnapshots] 清。
     */
    fun unregister(siteKey: String) {
        val site = sites.remove(siteKey) ?: return
        // 先置位再清：在途的登录结束时不能再把快照写回（CodeRabbit #9）
        site.markUnregistered()
        site.forget()
        backends.values.forEach { runCatching { it.snapshots.remove(siteKey) } }
        recordDiagnostic("INFO", siteKey, "站点已注销，会话快照已清除")
    }

    /** 清掉所有站点的内存会话状态，落盘的 cookie 和快照不动（切账号前用，切回来还能复用）。 */
    fun forgetAllSites() {
        sites.values.forEach { it.forget() }
    }

    val activeSiteCount: Int get() = sites.values.count { it.hasLogin }

    /** 切账号时清掉宿主侧与账号绑定的共享缓存。 */
    @Volatile var onAccountSwitched: (() -> Unit)? = null

    /** 一网通办登录成功后把令牌交给宿主。 */
    @Volatile var onYwtbToken: ((String) -> Unit)? = null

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
    /**
     * 账号状态锁（CodeRabbit 五轮）：[credentials] 的每次写入与 [AccountContext.switchEpoch]
     * 的推进都在这把锁内成对完成，[credentialsWithEpoch] 才能在同一把锁里读到必然同源的
     * (凭据, 代数) 快照——不会出现「旧凭据 + 新代数」的错配组合。
     */
    private val accountStateLock = Any()

    @Volatile var credentials: Pair<String, String>? = null
        private set
    @Volatile var accountType: XJTULogin.AccountType = XJTULogin.AccountType.UNDERGRADUATE

    /**
     * [userConfirmed]：用户在登录界面亲手确认过这组密码（哪怕和原来一样）。这时也解除熔断，让它去统一认证实际验一次——
     * 被拒了会再熔断；不解除的话，熔断后用户只能杀进程或切号。后台恢复会话时传 false，只有凭据真变了才解除。
     */
    fun setCredentials(username: String, password: String, userConfirmed: Boolean = false) {
        synchronized(accountStateLock) {
            val old = credentials
            credentials = username to password
            // 换了密码或用户亲手确认：统一认证那边的「拒过」名单也放行这个账号
            if (userConfirmed || (old != null && old != credentials)) CasGate.forgetRejected(username)
            if ((userConfirmed || (old != null && old != credentials)) && _passwordInvalidated.value) {
                _passwordInvalidated.value = false
                _passwordInvalidatedSite.value = ""
                Log.i(TAG, "Credentials updated, password invalidation cleared")
            }
        }
    }

    /**
     * 凭据与其所属账号代数的原子快照：读到的代数一定是这份凭据所属账号的代数。
     * 拿它传给 [SiteSession.ensureLogin] / [SiteSession.executeWithReAuth] 的
     * `accountEpoch`，就能保证凭据只可能登进它所属账号的会话。无凭据时返回 null。
     */
    fun credentialsWithEpoch(): Pair<Pair<String, String>, Long>? = synchronized(accountStateLock) {
        credentials?.let { it to AccountContext.switchEpoch }
    }

    fun clearCredentials() {
        synchronized(accountStateLock) { credentials = null }
        _passwordInvalidated.value = false
        _passwordInvalidatedSite.value = ""
        backends.values.forEach { it.clearAuth() }
        sites.values.forEach { it.invalidateLogin() }
    }

    // ── 密码全局失效 ─────────────────────────────────────
    private val _passwordInvalidated = MutableStateFlow(false)

    private val _passwordInvalidatedSite = MutableStateFlow("")

    /** 密码已失效熔断：界面（弹窗、登录页报错）只读这一份。 */
    val passwordInvalidated: kotlinx.coroutines.flow.StateFlow<Boolean> get() = _passwordInvalidated

    /** 触发熔断的站点名。 */
    val passwordInvalidatedSite: kotlinx.coroutines.flow.StateFlow<String> get() = _passwordInvalidatedSite

    /**
     * 任一站点确认凭据无效时调用。所有后续 ensureLogin 将立即抛 [PasswordInvalidatedException]，
     * 阻断同账号的连续错密请求。用户重新输入凭据（[setCredentials]）后状态自动清除。
     */
    fun reportPasswordInvalidated(siteKey: String, siteName: String) {
        if (_passwordInvalidated.value) return
        _passwordInvalidated.value = true
        _passwordInvalidatedSite.value = siteName.ifEmpty { siteKey }
        recordDiagnostic("ERROR", siteKey, "凭据被判定无效：${siteName.ifEmpty { siteKey }}")
        Log.w(TAG, "Password invalidated by site=$siteKey")
    }

    @Throws(PasswordInvalidatedException::class)
    fun checkPasswordValid() {
        if (_passwordInvalidated.value) {
            throw PasswordInvalidatedException(_passwordInvalidatedSite.value, "密码已失效，请更新")
        }
    }

    // ── 站点登录失败冷却 ─────────────────────────────────
    private val loginFailedAt = ConcurrentHashMap<String, Long>()
    private val loginCooldownMs = TimeUnit.SECONDS.toMillis(60)

    @Throws(LoginCooldownException::class)
    fun checkLoginCooldown(siteKey: String, siteName: String) {
        val failedAt = loginFailedAt[siteKey] ?: return
        val remainMs = loginCooldownMs - (System.currentTimeMillis() - failedAt)
        if (remainMs > 0) {
            recordDiagnostic("WARN", siteKey, "登录失败冷却中，${((remainMs + 999) / 1000).coerceAtLeast(1)} 秒后可重试")
            throw LoginCooldownException(
                siteName = siteName.ifEmpty { siteKey },
                retryAfterSeconds = ((remainMs + 999) / 1000).coerceAtLeast(1)
            )
        }
        loginFailedAt.remove(siteKey, failedAt)
    }

    fun reportLoginFailure(siteKey: String) {
        loginFailedAt[siteKey] = System.currentTimeMillis()
        recordDiagnostic("WARN", siteKey, "登录失败，进入 60 秒冷却")
    }

    fun clearLoginFailure(siteKey: String) {
        loginFailedAt.remove(siteKey)
        recordDiagnostic("INFO", siteKey, "登录失败冷却已清除")
    }

    /**
     * WEBVPN backend 的网关自认证。支持 WebVPN 的业务站点在校外访问前先调用这里，
     * 之后业务 URL 仍按原始域名构造，由 [com.xjtu.toolbox.webvpn.WebVpnInterceptor] 无感改写。
     *
     * 新鲜窗口内直接用；否则先 [resumeWebVpnGateway]（网关或统一认证还活着就免密续上），
     * 都不行才提交密码。
     *
     * 主线程安全：整个流程切到 IO——调用方常在界面协程里，而票据检查要读 cookie，
     * 首次读会在主线程打开加密存储。
     *
     * @param foreground 用户在等（后台静默刷新传 false），在 [LoginGate] 上排在后台前面。
     */
    @Throws(IOException::class, PasswordInvalidatedException::class)
    suspend fun ensureWebVpnLogin(foreground: Boolean = true) = withContext(Dispatchers.IO) { ensureWebVpnLoginOnIo(foreground) }

    private suspend fun ensureWebVpnLoginOnIo(foreground: Boolean) {
        checkSessionGuard()
        // 先记账号代数、再取 backend：等网关门闩、续网关期间切了号，就不能拿新账号的密码去登旧账号的
        // 网关 cookie（或反过来）。提交密码前对一遍代数和 backend 都还是进门时那一份
        val entryEpoch = AccountContext.switchEpoch
        val backend = backend(AccessMode.WEBVPN)
        if (isWebVpnGatewayFresh(backend)) return
        backend.loginGate.withLock(foreground) {
            checkSessionGuard()
            if (isWebVpnGatewayFresh(backend)) return@withLock
            val resumed = resumeWebVpnGateway(backend)
            checkSessionGuard()
            if (resumed) {
                backend.markWebVpnReady()
                return@withLock
            }
            if (backend.webvpnSelfLoggedIn) {
                recordDiagnostic("WARN", "webvpn", "网关与统一认证会话都已失效，准备重新认证")
                backend.markWebVpnStale()
            }
            checkPasswordValid()
            checkLoginCooldown("webvpn", "WebVPN")
            val (creds, credEpoch) = credentialsWithEpoch() ?: throw IOException("还没登录校园账号")
            if (credEpoch != entryEpoch || backend(AccessMode.WEBVPN) !== backend) throw AccountSwitchedException("WebVPN")
            val login = XJTULogin(
                WebVpnUtil.WEBVPN_LOGIN_URL,
                existingClient = backend.client,
                visitorId = fpVisitorId,
                cachedRsaKey = cachedRsaKey,
                cookieJar = backend.cookieJar,
            )
            var result = login.login(creds.first, creds.second)
            while (true) {
                checkSessionGuard()
                when (result.state) {
                    LoginState.SUCCESS -> {
                        adoptFromLogin(login)
                        backend.markWebVpnReady()
                        clearLoginFailure("webvpn")
                        recordDiagnostic("INFO", "webvpn", "WebVPN 网关登录成功")
                        Log.d(TAG, "WebVPN gateway login ok")
                        return@withLock
                    }
                    LoginState.FAIL -> {
                        val msg = result.message.ifBlank { "未知错误" }
                        // 统一认证明确拒了密码（它自己的 401 或密码错提示，不会是业务站的 401）：熔断，
                        // 和站点登录同一套上报。放在票据兜底之前：上次留下的旧票据不能把真的密码错盖过去
                        if (result.credentialRejected) {
                            recordDiagnostic("ERROR", "webvpn", "WebVPN 凭据无效：$msg")
                            reportPasswordInvalidated("webvpn", "WebVPN")
                            throw PasswordInvalidatedException("WebVPN", msg)
                        }
                        // 网关已登录时 /login?cas_login=true 会 302 回它记住的上次访问地址（可能是某个
                        // 业务 API，不带业务会话就返回 401/403），这与网关认证是否成功无关。
                        // 有网关 ticket，或落地在 /https/... 代理路径上，就说明网关已认我们；
                        // 否则会误判失败并触发 60 秒冷却，所有走 WebVPN 的站点都连不上。
                        if (backend.cookieJar.findCookieByName(WEBVPN_TICKET_COOKIE) != null ||
                            com.xjtu.toolbox.webvpn.WebVpnUtil.getOriginalUrl(login.finalUrl) != null
                        ) {
                            backend.markWebVpnReady()
                            clearLoginFailure("webvpn")
                            recordDiagnostic(
                                "INFO", "webvpn",
                                "WebVPN 网关已认证（落地页返回 $msg，属目标业务接口响应，非网关问题）"
                            )
                            Log.d(TAG, "WebVPN gateway already authenticated; ignoring target-site status: $msg")
                            return@withLock
                        }
                        reportLoginFailure("webvpn")
                        throw IOException("WebVPN 登录失败：$msg")
                    }
                    LoginState.REQUIRE_MFA -> {
                        val ctx = result.mfaContext ?: throw IOException("WebVPN 没有返回可用的验证信息，请稍后重试")
                        // 后台（预热、首页刷新）不弹窗、不发短信，留给用户下次点开时处理
                        if (!foreground) throw MfaRequiredException("WebVPN")
                        if (ctx.flow == MFAFlow.MFA_DETECT) ctx.sendVerifyCode()
                        if (!verifyMfaWithUser("webvpn", "WebVPN（非校园网接入）", ctx)) throw MfaCancelledException("WebVPN")
                        checkSessionGuard()
                        result = login.login()
                    }
                    LoginState.REQUIRE_CAPTCHA -> throw IOException("WebVPN 需要图形验证码")
                    LoginState.REQUIRE_ACCOUNT_CHOICE -> result = login.login(accountType = accountType)
                }
            }
        }
    }

    // ── 会话预热 ─────────────────────────────────────────

    /**
     * 在用户点开之前，把 [siteKeys]（最近常用的几个站点）确认好：从快照恢复并探活，必要时免密登录，
     * 点开时直接命中免检窗口。校外时也把网关续上。首页刷新每轮先调一次（冷启动、回前台、
     * 切网都会触发），保活循环定期再调，让服务端会话别因闲置被回收。
     *
     * 只走静默路径：后台优先级、撞到短信验证就放弃。这一边从没登录过（直连没有 TGC、经网关没有
     * 网关票据）就不碰，不在后台替用户首次登录；登录过而统一认证也过期了，照常补登一次。
     * 失败静默吞掉，最多回到「点开时再登」。
     */
    suspend fun warmUp(siteKeys: List<String>) = withContext(Dispatchers.IO) {
        val creds = credentials ?: return@withContext
        if (_passwordInvalidated.value) return@withContext
        for (key in siteKeys) {
            val site = sites[key] ?: continue
            if (followsAccessMode(site)) awaitAccessMode()
            if (!hasSessionHint(site)) continue
            try {
                site.ensureLogin(creds.first, creds.second, silent = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "warm-up skipped $key: ${e.message}")
            }
        }
        // 常用站点可能都能直连，校外时就没人碰网关；闲置过期后，第一次开经网关的站点得先重登它
        awaitAccessMode()
        if (_currentAccessMode.value == AccessMode.WEBVPN && hasLiveWebVpnTicket(backend(AccessMode.WEBVPN))) {
            try {
                ensureWebVpnLoginOnIo(foreground = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "warm-up skipped webvpn: ${e.message}")
            }
        }
    }

    private fun hasSessionHint(site: SiteSession): Boolean {
        val b = site.backend ?: return false
        val cookie = if (b.accessMode == AccessMode.WEBVPN) WEBVPN_TICKET_COOKIE else "TGC"
        return runCatching { b.cookieJar.findCookieByName(cookie) }.getOrNull() != null
    }

    // ── MFA 状态机宿主 ──────────────────────────────────
    private val _activeMfaRequest = MutableStateFlow<MfaRequest?>(null)
    val activeMfaRequest: StateFlow<MfaRequest?> = _activeMfaRequest

    private val mfaMutex = Mutex()

    private val _awaitingMfaInput = MutableStateFlow(false)
    /** 正在等用户输验证码（不含校验验证码那次请求）；登录的总时限在这段时间里暂停。 */
    val awaitingMfaInput: StateFlow<Boolean> = _awaitingMfaInput

    /** 当前挂着的 [MfaDialogHost] 数，0 表示没有 UI 能接住 MFA 询问。 */
    private val mfaHosts = java.util.concurrent.atomic.AtomicInteger(0)

    /** [MfaDialogHost] 挂载时登记，返回的函数在卸载时调用。 */
    fun attachMfaHost(): () -> Unit {
        mfaHosts.incrementAndGet()
        val detached = java.util.concurrent.atomic.AtomicBoolean(false)
        return { if (detached.compareAndSet(false, true)) mfaHosts.decrementAndGet() }
    }

    /**
     * [LoginState.REQUIRE_MFA] 时调用：弹窗向用户要短信验证码并当场校验，验证码不对就留在弹窗里
     * 让用户重输（最多 [MFA_MAX_ATTEMPTS] 次）。同一时刻仅一个 MFA 询问在挂起。
     *
     * 每次等待都有超时：没有弹窗宿主的页面发起的询问永远等不到输入，而登录占着这一边的
     * [LoginGate]，无限期挂起会把同一边其余站点的登录一起锁死。
     *
     * @return true 验证通过；false 用户取消或等待超时。
     * @throws IOException 没有能弹窗的界面、网络失败，或验证码错得太多次。
     */
    @Throws(IOException::class)
    suspend fun verifyMfaWithUser(siteKey: String, siteName: String, ctx: MFAContext): Boolean {
        if (mfaHosts.get() == 0) {
            Log.w(TAG, "verifyMfaWithUser($siteKey): no MFA host mounted")
            throw IOException("现在没有可以输入验证码的界面，请回到应用里再试一次")
        }
        return mfaMutex.withLock {
            val req = MfaRequest(siteKey, siteName, ctx)
            _activeMfaRequest.value = req
            try {
                repeat(MFA_MAX_ATTEMPTS) {
                    _awaitingMfaInput.value = true
                    val code = (try {
                        kotlinx.coroutines.withTimeoutOrNull(MFA_WAIT_TIMEOUT_MS) { req.awaitCode() }
                    } finally {
                        _awaitingMfaInput.value = false
                    }) ?: return@withLock false
                    try {
                        withContext(Dispatchers.IO) { ctx.verifyCode(code) }
                        return@withLock true
                    } catch (e: IOException) {
                        throw e
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        req.reject() // 服务端明确拒绝了这个验证码，弹窗留着让用户重输
                    }
                }
                throw IOException("验证码输错次数太多，请稍后再试")
            } finally {
                _activeMfaRequest.value = null
            }
        }
    }

    // ── 跨站点共享缓存 ──────────────────────────────────
    /** 设备指纹 ID。首个完成登录的 site 写入后，其余 site 复用以避免重复触发 MFA。 */
    @Volatile var fpVisitorId: String? = null
    @Volatile var cachedRsaKey: String? = null

    fun adoptFromLogin(login: XJTULogin) {
        if (fpVisitorId == null) fpVisitorId = login.fpVisitorId
        if (cachedRsaKey == null) cachedRsaKey = login.getRsaPublicKey()
    }

    /**
     * 切换账号时重建 backends：用目标账号命名空间的 cookieJar 实例化两个新 [SessionBackend]，
     * 重新绑定所有已注册 site 的 backend，并清空凭据/指纹/RSA/熔断/冷却等账号相关状态。
     *
     * 调用方应在切换前后自行更新 [AccountContext.activeAccountId] 与 [credentials]。
     *
     * @param accountSuffix 命名空间后缀（形如 "_学号"），由 [com.xjtu.toolbox.account.AccountContext.suffixFor] 派生
     */
    fun reconfigureForAccount(accountSuffix: String) {
        // 代数推进与旧凭据清除必须在账号状态锁内成对出现（CodeRabbit 五轮）：
        // credentialsWithEpoch() 的读者拿到的 (凭据, 代数) 才不会跨账号错配
        synchronized(accountStateLock) {
            advanceSwitchEpoch()
            credentials = null
        }
        // 真换了账号才让宿主丢掉它自己那份与账号绑定的缓存（`:app` = 一网通办令牌
        // CampusProbe.ywtbToken）；冷启动从匿名恢复到当前账号不算。
        if (backendSuffix != null && backendSuffix != accountSuffix) onAccountSwitched?.invoke()
        backendSuffix = accountSuffix
        // 挂着的 MFA 是旧账号的：验证码发到了旧账号手机上，填了也只会登进旧账号
        _activeMfaRequest.value?.cancel()
        synchronized(backendsLock) {
            // 旧 backends 的 cookieJar 不主动 clear——其磁盘文件保留以便切回该账号时复用；
            // 但主动驱逐其连接池里的空闲连接，避免频繁切账号累积 socket fd。
            backends.values.forEach { runCatching { it.client.connectionPool.evictAll() } }
            backends = buildBackends(accountSuffix)
        }
        // 重新绑定每个 site 到新 backend（恢复该账号的站点快照）；不跟随全局模式的 site 永远绑 NORMAL（见 followsAccessMode）。
        // 与 register 同锁（sitesLock）：这里不能漏绑正在注册的站点，也不能与「bind + 入表」交错
        synchronized(sitesLock) { sites.values.forEach { it.bind(backendFor(it)) } }
        // 清空账号相关共享状态（凭据已在上方与代数推进一起清掉）
        fpVisitorId = null
        cachedRsaKey = null
        _passwordInvalidated.value = false
        _passwordInvalidatedSite.value = ""
        loginFailedAt.clear()
        recordDiagnostic("INFO", "account", "SessionManager reconfigured for suffix=$accountSuffix")
    }

    /**
     * 回到未登录（匿名）命名空间，并清空它。匿名罐里若留着 TGC，
     * 下一个在「我的」页登录的人会经 SSO 直接复用上一个人的会话。
     */
    fun reconfigureForAnonymous() {
        reconfigureForAccount(ANONYMOUS_SUFFIX)
        backends.values.forEach { it.clearAuth() }
    }

    /** 还没有账号时匿名命名空间里不该有会话。开始登录前清一次，免得早先遗留的 TGC 让新登录直通别人的会话。 */
    fun purgeAnonymousSession() {
        if (AccountContext.activeAccountId == null) backends.values.forEach { it.clearAuth() }
    }

    /**
     * 首次登录发生在匿名命名空间：把这次产生的 cookie 搬进账号命名空间，匿名罐清空。
     * 站点快照不搬：换绑后各站点凭搬过去的 TGC 免密登一次即可。
     */
    fun adoptAnonymousSession(accountSuffix: String) {
        val old = backends
        val raws = old.mapValues { it.value.cookieJar.exportRaw() }
        old.values.forEach { it.clearAuth() }
        reconfigureForAccount(accountSuffix)
        raws.forEach { (mode, raw) -> if (raw.isNotBlank()) backend(mode).cookieJar.importRaw(raw) }
    }

    private fun hasLiveWebVpnTicket(backend: SessionBackend): Boolean =
        backend.cookieJar.findCookieByName(WEBVPN_TICKET_COOKIE) != null

    private fun isWebVpnGatewayFresh(backend: SessionBackend): Boolean {
        if (!backend.webvpnSelfLoggedIn || !hasLiveWebVpnTicket(backend)) return false
        val age = elapsedRealtimeMs() - backend.webvpnValidatedAt
        return backend.webvpnValidatedAt > 0L && age in 0 until WEBVPN_VALIDATE_TTL_MS
    }

    /**
     * 跟完 `/login?cas_login=true` 的整条跳转：网关会话还在就直接落回网关；网关过期但统一认证还登着，
     * 这一趟就是一次免密登录，网关顺手发新票。最终停在统一认证（登录、短信验证等任意页）或网关登录前页
     * 才算失效。只看第一跳不行：网关正常时也会先 302 到统一认证。网络异常照常抛出。
     */
    private fun resumeWebVpnGateway(backend: SessionBackend): Boolean {
        val request = okhttp3.Request.Builder().url(WebVpnUtil.WEBVPN_LOGIN_URL).get().build()
        return backend.client.newCall(request).execute().use { response ->
            val url = response.request.url
            val resumed = !WebVpnUtil.isLoginLanding(url) && XJTULogin.casPath(url) == null
            Log.d(TAG, "WebVPN resume: ${if (resumed) "ok" else "needs login"} (code=${response.code})")
            resumed
        }
    }

    companion object {
        /** 切号代数加一。锁 [AccountContext]：通知发布方在同一把锁里核对代数再发，核对通过到发完之间切号插不进来。 */
        fun advanceSwitchEpoch() = synchronized(AccountContext) { AccountContext.advanceSwitchEpoch() }

        /**
         * 本进程当前在用的会话管家。
         *
         * 后台任务（WorkManager）拿它复用前台已经建好的会话，而不是另起一个——
         * 两个 [SessionManager] 会各自持有同名 cookie jar，互相覆盖对方写下的 cookies，
         * 表现为「后台跑完一轮之后前台要重登」。App 进程已死时这里是 null，
         * 由后台任务自己按当前账号建一个临时的（见 `HeadlessSessions`）。
         */
        @Volatile
        var active: SessionManager? = null

        private const val TAG = "SessionManager"

        /** 未登录时 backends 所在命名空间。 */
        const val ANONYMOUS_SUFFIX = "_default"
        private const val WEBVPN_TICKET_COOKIE = "wengine_vpn_ticketwebvpn_xjtu_edu_cn"
        private const val WEBVPN_VALIDATE_TTL_MS = 120_000L

        /** 每轮预热几个常用站点（[warmUp]）。 */
        const val WARM_SITES = 4

        /** 等校内外判定的上限。判定一般 1 秒内落定；卡住时按当前模式继续，交给失败自愈。 */
        private const val ACCESS_MODE_WAIT_MS = 15_000L

        /** [verifyMfaWithUser] 每次等输入的最长时间，留够用户看到弹窗、收短信、输入。 */
        private const val MFA_WAIT_TIMEOUT_MS = 150_000L
        private const val MFA_MAX_ATTEMPTS = 3
    }
}
