package com.xjtu.toolbox.auth

import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.account.freshRsaPublicKey
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.app.l10n.AppStrings

/** 一次站点登录最多跑这么久（等用户输验证码的时间不算）；页面离开后也按它封顶。 */
private const val LOGIN_RUN_LIMIT_MS = 60_000L

/** 切网后那轮登录被作废时，隔这么久按新的一边再登。 */
private const val REBIND_RETRY_MS = 500L

// ── 登录状态 ──────────────────────────────

class AppLoginState internal constructor(
    private val probe: suspend AppLoginState.() -> CampusProbe.Verdict,
) : com.xjtu.toolbox.account.AppLoginStateHolder, com.xjtu.toolbox.main.SiteLoginHost {
    constructor() : this({ CampusProbe.detect(ywtbToken()) })

    override var activeUsername by mutableStateOf("")
    // 会话真相唯一来源：sessionManager.getSite(siteKey)；cookie 只存在 SessionManager 的两个 backend 里。

    /**
     * 账号切换/新增/删除的一次性通知。MainActivity 的 LaunchedEffect 监听 → Snackbar，
     * mutableStateOf 由 Compose 自动重组；UI 取出后立即重置为 null（消费即焚）。
     */
    override var switchNotice by mutableStateOf<String?>(null)
    override fun consumeSwitchNotice(): String? {
        val n = switchNotice
        switchNotice = null
        return n
    }

    /** 新会话架构入口；由 [AppLoginStateViewModel] 创建时注入。 */
    var sessionManager: com.xjtu.toolbox.auth.SessionManager? = null

    override val sessionKey: Any? get() = sessionManager
    override val awaitingMfaInput: kotlinx.coroutines.flow.StateFlow<Boolean>? get() = sessionManager?.awaitingMfaInput
    override fun hasLogin(type: LoginType): Boolean = sessionManager?.getSiteOrNull(type.siteKey())?.hasLogin == true

    /** 设置项（连接模式、账号类型旧值）的来源，由 [AppLoginStateViewModel] 注入。 */
    var credentialStoreRef: CredentialStore? = null

    // 页面先进、登录在页内等：登录任务归进程，不归哪个页面或哪个窗口。
    // 用户等不及先返回、甚至关掉一镜到底的独立窗口，它照样跑完；再点开时接上的还是同一份。
    private val loginScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate,
    )

    /** 正在跑的站点登录，按「账号 + 站点」一份。切账号可能在后台线程清它，读写都锁住。 */
    private val siteLogins = HashMap<Pair<String, LoginType>, kotlinx.coroutines.Deferred<SiteLoginGateResult>>()

    /**
     * 登录 [type] 对应的站点：已经有一份在跑就接上它，不叠第二份。一次最多跑 [LOGIN_RUN_LIMIT_MS]；
     * 页面里等多久、超时怎么说由门禁自己定（见 `LoginGate`）。
     */
    override fun siteLogin(type: LoginType): kotlinx.coroutines.Deferred<SiteLoginGateResult> {
        // 账号与切号代数在锁里读：切号清任务表也在这把锁里，登记和清理不会交错
        return synchronized(siteLogins) {
            val account = accountId
            val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
            val key = account to type
            val mfaWaiting = awaitingMfaInput ?: kotlinx.coroutines.flow.MutableStateFlow(false)
            siteLogins[key]?.takeIf { it.isActive } ?: loginScope.async {
                // 到点连同正在阻塞读的请求一起取消，登录任务和站点锁才放得开
                withTimeoutPausedWhile(LOGIN_RUN_LIMIT_MS, mfaWaiting) {
                    com.xjtu.toolbox.network.cancellingCalls { runSiteLogin(type, account, epoch) }
                }
                    ?: SiteLoginGateResult(AppStrings.current.authSiteTimeout(type.label))
            }.also { siteLogins[key] = it }
        }
    }

    /**
     * 登到 [type] 的站点真有登录态为止。切网换绑会让 `ensureSite` 正常返回、却把这轮登录作废，
     * 这时按换绑后的那一边再登。登录途中切了账号则整次作废：会话守卫按发起时的切号代数 [epoch]
     * 拦住后续每一步，旧凭据不会落到新账号的后端上。重试与首次共用 [siteLogin] 的一个截止时间。
     */
    private suspend fun runSiteLogin(type: LoginType, account: String, epoch: Long): SiteLoginGateResult {
        val manager = sessionManager ?: return SiteLoginGateResult(AppStrings.current.authAccountNotRestored)
        var expiredRetried = false
        while (true) {
            if (accountId != account) return SiteLoginGateResult(AppStrings.current.authAccountSwitched)
            try {
                // 用户点开了这一页，算前台等待：豁免站点失败冷却
                val site = withSessionGuard({ com.xjtu.toolbox.account.AccountContext.switchEpoch == epoch && accountId == account }) {
                    manager.ensureSite(type, userInitiated = true)
                }
                if (accountId != account) return SiteLoginGateResult(AppStrings.current.authAccountSwitched)
                if (site.hasLogin) return SiteLoginGateResult(null)
                kotlinx.coroutines.delay(REBIND_RETRY_MS)
            } catch (e: StaleSessionOperation) {
                return SiteLoginGateResult(AppStrings.current.authAccountSwitched)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: AuthExpiredException) {
                if (expiredRetried) return SiteLoginGateResult(AppStrings.current.authSiteNotReady(type.label))
                expiredRetried = true
                // 登录态失效：清站点会话再完整登一次
                android.util.Log.w("AppLoginState", "AuthExpired for $type, retrying full SiteSession login")
                manager.getSiteOrNull(type.siteKey())?.invalidateLogin()
            } catch (e: Exception) {
                android.util.Log.e("AppLoginState", "ensureSite($type) failed", e)
                return SiteLoginGateResult(
                    com.xjtu.toolbox.error.FriendlyError.of(e, AppStrings.current.authConnectAction(type.label)),
                    (e as? LoginCooldownException)?.retryAfterSeconds ?: 0L,
                )
            }
        }
    }

    // ── 密码全局失效熔断 ──────────────────────────────────────────
    // 真相只有会话层那一份（SessionManager.passwordInvalidated：统一认证明确拒了密码时置上，
    // 换密码或用户亲手确认时解除）；这里只是读它，外加「要不要弹窗」这一个界面状态。

    /** 熔断中：统一认证明确拒了当前账号的密码，自动登录已暂停。 */
    val passwordInvalidatedLatch: Boolean get() = sessionManager?.passwordInvalidated?.value == true

    /** 触发熔断的站点名。 */
    val passwordInvalidatedSiteName: String get() = sessionManager?.passwordInvalidatedSite?.value.orEmpty()

    /** 「登录密码可能已变更」弹窗：已登录状态下熔断时弹一次（见 MainScreen）；登录页输错由登录页自己报。 */
    var passwordInvalidatedDialogVisible by mutableStateOf(false)

    /** 上一次看到的熔断值，按会话（[SessionManager]）记：见 [notePasswordLatch]。 */
    private var lastPasswordLatch: Pair<Int, Boolean>? = null

    /**
     * 记下这个会话熔断的最新值，返回它是不是刚刚亮起（之前没亮或没记过）。
     * 主界面和一镜到底的窗口各自收集熔断：同一次熔断只算一回，弹窗点掉后不会因为又开了个窗口再弹。
     */
    @Synchronized
    fun notePasswordLatch(manager: SessionManager, latched: Boolean): Boolean {
        // 只记身份不持有对象：切号后旧会话不该被这里留住
        val id = System.identityHashCode(manager)
        val before = lastPasswordLatch?.takeIf { it.first == id }?.second ?: false
        lastPasswordLatch = id to latched
        return latched && !before
    }

    // ── WebVPN：唯一真相是 SessionManager 的 WEBVPN backend，业务站点与浏览器路径共用同一份网关会话 ──

    private val webVpnBackend: com.xjtu.toolbox.auth.SessionBackend?
        get() = sessionManager?.backend(com.xjtu.toolbox.auth.AccessMode.WEBVPN)

    internal val webVpnClientOrNull: okhttp3.OkHttpClient?
        get() = webVpnBackend?.takeIf { it.webvpnSelfLoggedIn }?.client

    /** 网关会话可用（必要时探活、重登，可能弹 MFA）就返回它的 client，否则 null。 */
    suspend fun ensureWebVpnClient(): okhttp3.OkHttpClient? = try {
        sessionManager?.ensureWebVpnLogin()
        webVpnClientOrNull
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("WebVPN", "ensureWebVpnClient failed: ${e.message}")
        null
    }

    /**
     * Screen 内部捕获 [AuthExpiredException] 时调用：清掉 cached login + 让 nav 自动重新进入。
     * 用户表现为：返回首页 → 简短 loading → 自动回到原页面。
     */
    fun markStaleAndRetry(route: com.xjtu.toolbox.nav.AppRoute, window: String = PendingRetry.MAIN_WINDOW) {
        android.util.Log.w("AppLoginState", "markStaleAndRetry(${route.id}, $window)")
        route.loginType?.let(::clearLogin)
        pendingRetry = PendingRetry(route, retrySession(), window)
    }

    private val autoReopenGuard = AutoReopenGuard()

    /** 登录失效后这一页该不该自动重开（见 [AutoReopenGuard]）；按账号会话分开记，切号后重新算。 */
    internal fun autoReopenDecision(route: com.xjtu.toolbox.nav.AppRoute): AutoReopenGuard.Decision =
        autoReopenGuard.decide("${route.id}|${retrySession()}", System.currentTimeMillis())

    /**
     * 等着重新打开的页面，由 [PendingRetry.window] 那个窗口消费（主界面在 [com.xjtu.toolbox.main.AppRoot]，
     * 一镜到底的独立页在它自己的宿主里）；[session] 不是当前会话（切号、进出演示）就丢弃。
     */
    var pendingRetry by mutableStateOf<PendingRetry?>(null)

    /**
     * @param window 在哪个窗口里重开（`AppWindow.id`）。主界面被独立页盖住时也还活着：不分窗口的话，
     * 独立页里过期的页面会被主界面在底下悄悄重开，等用户关掉独立页才莫名弹出来。
     */
    data class PendingRetry(
        val route: com.xjtu.toolbox.nav.AppRoute,
        val session: String,
        val window: String = MAIN_WINDOW,
    ) {
        companion object {
            /** 与 `AppWindow.MAIN` 同值（auth 不依赖 main 包）。 */
            const val MAIN_WINDOW = "main"
        }
    }

    fun retrySession(): String = "${com.xjtu.toolbox.account.AccountContext.activeAccountId}|${com.xjtu.toolbox.account.AccountContext.switchEpoch}|${com.xjtu.toolbox.dev.DemoOptions.generation}"

    // 每次回调创建新对象，按引用辨别代次。防抖或探测取消时保留本轮未消费的换网信息。
    private class NetworkRevision(val switched: Boolean = false, val evict: Boolean = false)
    private val networkGuard = Any()
    private var network = NetworkRevision()

    internal fun noteNetworkChange(online: Boolean, switched: Boolean, routeChanged: Boolean) {
        synchronized(networkGuard) {
            network = NetworkRevision(network.switched || switched, network.evict || switched || routeChanged)
            hasNetwork = online
            campusDetectTime = 0L
            offlineAt = 0L
        }
    }

    /** 改偏好和系统网络回调都强制重探；会话恢复与普通访问可以复用同一网络下的缓存。 */
    suspend fun onNetworkChanged(): Boolean = campusDetectMutex.withLock { redetect() }

    override suspend fun ensureCampusDetected() {
        campusDetectMutex.withLock {
            synchronized(networkGuard) {
                val now = System.currentTimeMillis()
                if (isOnCampus != null && now - campusDetectTime < CAMPUS_CACHE_MS) return
                if (now - offlineAt < OFFLINE_RETRY_MS) return
            }
            redetect()
        }
    }

    private suspend fun redetect(): Boolean {
        val revision = synchronized(networkGuard) {
            campusDetectTime = 0L
            network
        }
        val owner = retrySession()
        val manager = sessionManager
        val mode = credentialStoreRef?.networkMode
        val allSites = credentialStoreRef?.allSitesViaWebVpn
        val prev = isOnCampus
        if (revision.switched) manager?.unsettleAccessMode()
        try {
            if (revision.evict) manager?.evictConnections()
            credentialStoreRef?.let {
                manager?.setAllSitesViaWebVpn(it.allSitesViaWebVpn)
                syncRouteSettings(it)
            }
            val now = detectCampusNetwork(mode, trustFirst = revision.switched)
            val caller = currentCoroutineContext()
            // 会话恢复或其他页面触发的探测不归网络回调协程所有。代次核对与发布之间不能插入换网。
            synchronized(networkGuard) {
                caller.ensureActive()
                if (revision !== network || owner != retrySession() || manager !== sessionManager ||
                    mode != credentialStoreRef?.networkMode || allSites != credentialStoreRef?.allSitesViaWebVpn
                ) return false
                if (now == null) {
                    offlineAt = System.currentTimeMillis()
                    return false
                }
                isOnCampus = now
                manager?.onNetworkChanged(if (now) AccessMode.NORMAL else AccessMode.WEBVPN)
                offlineAt = 0L
                campusDetectTime = System.currentTimeMillis()
                network = NetworkRevision()
                if (prev != null && prev != now) {
                    webVpnBackend?.markWebVpnStale()
                    return true
                }
                return false
            }
        } finally {
            manager?.settleAccessMode()
        }
    }

    var isOnCampus by mutableStateOf<Boolean?>(null)   // null=未检测, true=校内, false=校外

    /**
     * 首页状态行要说清「怎么连」，不只是「在不在校园网」：设置里的连接模式（自动 / 强制直连 / 强制 WebVPN）
     * 和实验开关「校外全部经 WebVPN」。每次判校内外时从设置同步（改这两项设置也会触发重判）。
     */
    var networkModeSetting by mutableStateOf(com.xjtu.toolbox.data.CredentialStore.NETWORK_AUTO)
        private set
    var allSitesViaWebVpn by mutableStateOf(false)
        private set

    fun syncRouteSettings(store: com.xjtu.toolbox.data.CredentialStore) {
        networkModeSetting = store.networkMode
        allSitesViaWebVpn = store.allSitesViaWebVpn
    }

    /** 设备是否有可用网络，由 NetworkChangeWatcher 维护。 */
    var hasNetwork by mutableStateOf(true)

    // 网络检测结果缓存（10 分钟）
    private var campusDetectTime: Long = 0L
    private val CAMPUS_CACHE_MS = 10 * 60 * 1000L

    /** 上次判成「没网」的时刻。之后一小段时间里不重探，免得每个调用方各探一轮、各等一次超时。 */
    private var offlineAt: Long = 0L
    private val OFFLINE_RETRY_MS = 30_000L
    private val campusDetectMutex = Mutex()

    // 一网通办个人信息（登录后自动获取，在"我的"页面展示）
    override var ywtbUserInfo by mutableStateOf<com.xjtu.toolbox.ywtb.UserInfo?>(null)

    // 校园卡缓存刷新版本：余额/最近消费落盘后递增，驱动首页智能卡片重读缓存。
    var campusCardCacheVersion by mutableIntStateOf(0)

    // 缓存的昵称（从 CredentialStore 恢复，YWTB 加载前即可显示）
    override var cachedNickname by mutableStateOf<String?>(null)

    // 当前激活账号 ID（= 学号 / 手机号）。多账号隔离的根键。
    override var accountId by mutableStateOf("")

    /**
     * 清空全部「内存中」的会话/身份状态（不动磁盘命名空间数据）。
     * 切换账号前调用，确保旧账号的 ywtbUserInfo/nickname/cached login 不会泄露给新账号 UI。
     */
    override fun clearInMemorySessionState() {
        activeUsername = ""
        savedUsername = ""; savedPassword = ""
        sessionManager?.forgetAllSites()
        // 网关登录态随 backend 走：切账号时 reconfigureForAccount 会整体换掉 backends，
        // 这里额外置一次，覆盖「尚未 reconfigure 就先清内存态」的调用顺序。
        webVpnBackend?.markWebVpnStale()
        synchronized(networkGuard) {
            network = NetworkRevision()
            isOnCampus = null
            campusDetectTime = 0L
            offlineAt = 0L
        }
        ywtbUserInfo = null
        cachedNickname = null
        // 清账号和作废旧账号的站点登录在同一把锁里：门禁按账号重建，不会再等它们；
        // siteLogin 也在这把锁里读账号：旧账号的任务要么已登记（这里取消），要么之后读到的是空账号
        synchronized(siteLogins) {
            accountId = ""
            siteLogins.values.forEach { it.cancel() }
            siteLogins.clear()
        }
        passwordInvalidatedDialogVisible = false
        rejectedCredentials = null
        com.xjtu.toolbox.home.HomeSignals.clearAccountSignals()
        campusCardCacheVersion++  // 触发首页校园卡卡片重读（切到新账号命名空间缓存）
    }

    /**
     * 从一个 [com.xjtu.toolbox.account.Account] 载入身份到内存（切换账号或启动恢复时用）。
     * 仅设置内存态；磁盘 cookies 由 SessionManager.reconfigureForAccount 处理。
     */
    override fun loadIdentityFromAccount(account: com.xjtu.toolbox.account.Account) {
        // 先改全局账号、再改可观察的 accountId：界面按 accountId 重建 DataCache 等按账号绑定的
        // 对象时，全局上下文必须已经是新账号（本函数可能在后台线程执行，中间可能插进一次重组）。
        com.xjtu.toolbox.account.AccountContext.activeAccountId = account.accountId
        accountId = account.accountId
        savedUsername = account.accountId
        savedPassword = account.password
        activeUsername = account.accountId
        accountType = account.accountType
        // 路由表（:core 的 nav/AppRoute）也读它：研究生评教由页面自己登录
        com.xjtu.toolbox.account.AccountContext.activeAccountType = account.accountType
        cachedNickname = account.nickname
        sessionManager?.let {
            it.setCredentials(account.accountId, account.password)
            it.accountType = selectedCasAccountType()
            it.fpVisitorId = account.fpVisitorId
            it.cachedRsaKey = account.freshRsaPublicKey(System.currentTimeMillis())
        }
    }

    // 保存的凭据（内存中），用于自动登录其他系统
    override var savedUsername: String = ""
    override var savedPassword: String = ""
    override var accountType by mutableStateOf(com.xjtu.toolbox.auth.AccountType.UNDERGRADUATE)

    override val hasCredentials: Boolean get() = savedUsername.isNotEmpty() && savedPassword.isNotEmpty()
    val isLoggedIn: Boolean get() = activeUsername.isNotEmpty()

    private fun selectedCasAccountType(): XJTULogin.AccountType {
        // 优先用内存中当前账号的 accountType（多账号隔离后每个账号各自持有），
        // 仅在尚未载入时回退到 CredentialStore 旧单值。
        val currentAccountType = if (accountId.isNotEmpty()) accountType else (credentialStoreRef?.accountType ?: accountType)
        return if (currentAccountType == com.xjtu.toolbox.auth.AccountType.POSTGRADUATE) {
            XJTULogin.AccountType.POSTGRADUATE
        } else {
            XJTULogin.AccountType.UNDERGRADUATE
        }
    }

    /** [prepareCredentialsForLogin] 之前会话层的凭据与账号类型，失败时由 [discardPreparedCredentials] 还原。 */
    private var credentialsBeforeAttempt: Pair<Pair<String, String>?, XJTULogin.AccountType>? = null

    /** 正在尝试的那组凭据；失败且被判密码错时转存到 [rejectedCredentials]。 */
    private var attemptedCredentials: Pair<String, String>? = null

    /** 最近一次被 CAS 明确拒绝的凭据，见 [prepareCredentialsForLogin]。 */
    private var rejectedCredentials: Pair<String, String>? = null

    /**
     * 把一次登录尝试的凭据交给会话层，但不把 UI 提前切成“已登录”。
     * 认证成功后载入已提交的账号并调用 [finishPreparedLogin]；失败调用 [discardPreparedCredentials]。
     */
    fun prepareCredentialsForLogin(username: String, password: String) {
        sessionManager?.let { credentialsBeforeAttempt = it.credentials to it.accountType }
        attemptedCredentials = username to password
        // 用户亲手提交一组密码，就解除密码失效熔断，去统一认证实际验一次（哪怕和原来的一样：
        // 熔断可能是别的原因误触发的，不给验就只能杀进程）。唯独刚被统一认证明确拒掉的那一组原样重交不放行，
        // 免得同一个错密码被反复提交、招来限流锁号。
        val confirmable = (username to password) != rejectedCredentials
        if (confirmable) passwordInvalidatedDialogVisible = false
        sessionManager?.let {
            it.setCredentials(username, password, userConfirmed = confirmable)
            it.accountType = selectedCasAccountType()
        }
    }

    /**
     * 登录失败时撤销 [prepareCredentialsForLogin]：会话层退回尝试之前的凭据（之前没有就清空）。
     *
     * 不撤销的话，UI 这边仍是旧身份，会话层却留着这次输错的密码——后台保活、定时刷新、
     * 首页统计都拿会话层凭据自动登录，会反复用错密码撞 CAS，招来限流甚至锁号。
     */
    fun discardPreparedCredentials() {
        // 这次失败若是 CAS 明确判了密码错（熔断已上），记下这组凭据，原样重试时不解熔断
        if (passwordInvalidatedLatch) rejectedCredentials = attemptedCredentials
        attemptedCredentials = null
        val (previous, previousType) = credentialsBeforeAttempt ?: return
        credentialsBeforeAttempt = null
        val sm = sessionManager ?: return
        if (previous != null) sm.setCredentials(previous.first, previous.second) else sm.clearCredentials()
        sm.accountType = previousType
    }

    internal fun finishPreparedLogin() {
        credentialsBeforeAttempt = null
        attemptedCredentials = null
        rejectedCredentials = null
    }

    /** 清除指定子系统的会话（用于 reAuth 失败后强制 full login）。 */
    fun clearLogin(type: LoginType) {
        sessionManager?.getSiteOrNull(type.siteKey())?.invalidateLogin()
    }

    /**
     * 检测是否在校园网内。这里只返回候选结果，离线返回 null，探测本身见 [CampusProbe]。
     *
     * 波动保护：只凭「内网探针全连不上」得出的弱结论若和缓存不同，隔 1.5 秒再探一次，
     * 两次一致才改判；探针连上或服务器明确回答的强结论直接采用，刚换了网络（[trustFirst]）
     * 也直接采用。手机这会儿没网时不改判。
     *
     * 手动模式短路：用户在「设置 → 连接模式」选了「强制直连」/「强制 WebVPN」时，
     * 跳过探测直接返回对应结果。
     */
    private suspend fun detectCampusNetwork(mode: String?, trustFirst: Boolean): Boolean? {
        when (mode) {
            CredentialStore.NETWORK_DIRECT -> return true
            CredentialStore.NETWORK_VPN -> return false
            else -> {} // 自动检测：走下面的真实探测逻辑
        }
        if (!hasNetwork) return null
        val cached = isOnCampus
        val first = probe()
        if (first.offline) return null
        val result = if (first.strong || trustFirst || cached == null || cached == first.onCampus) {
            first.onCampus
        } else {
            kotlinx.coroutines.delay(1500L)
            val second = probe()
            if (!second.offline && second.onCampus == first.onCampus) second.onCampus
            else cached.also { android.util.Log.d("Campus", "detectCampus: 复查不一致（$second），按波动处理，保留 $cached") } // l10n-ignore
        }
        android.util.Log.d("Campus", "detectCampus: final result=$result (${first.why})")
        return result
    }

    /** 一网通办登录后才有；networkCheck 要带它。 */
    private suspend fun ywtbToken(): String? =
        sessionManager?.getSiteOrNull(LoginType.YWTB.siteKey())?.localToken?.get("id_token")
            ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CampusProbe.ywtbToken }

    // 登出只走 AccountManager.logoutCurrent：它会把会话层切回匿名命名空间并清掉凭据。
}

/**
 * 全局 AppLoginState 入口。Screen 通过 `LocalAppLoginState.current` 拿到 loginState，
 * 用于在 catch AuthExpiredException 时调用 `markStaleAndRetry(type)` 静默重新登录。
 *
 * 由 AppNavigation 顶层 CompositionLocalProvider 提供。
 */
val LocalAppLoginState = staticCompositionLocalOf<AppLoginState> {
    error("LocalAppLoginState not provided. Wrap with CompositionLocalProvider in AppNavigation.")
}

// ── ViewModel：状态不因 Configuration Change（旋转 / 深色切换）而丢失 ──

class AppLoginStateViewModel(application: android.app.Application) : androidx.lifecycle.AndroidViewModel(application) {
    val loginState = AppLoginState()
    val credentialStore = CredentialStore(application)
    val accountStore = com.xjtu.toolbox.account.AccountStore()

    /** 新会话架构入口：双 backend、SiteSession 注册中心、MFA 状态机宿主。 */
    val sessionManager = com.xjtu.toolbox.auth.SessionManager()

    init {
        CampusProbe.attach(sessionManager)
    }

    /** 多账号编排器。 */
    val accountManager = com.xjtu.toolbox.account.AccountManager(application, accountStore)

    init {
        // 注入会话管家（无需 LaunchedEffect，ViewModel 创建时即完成）
        loginState.sessionManager = sessionManager
        loginState.credentialStoreRef = credentialStore
        loginState.syncRouteSettings(credentialStore)
        // 注册站点之前先定好：开着「校外全部经 WebVPN」时，钉死直连的站点冷启动也要等校内外判定
        sessionManager.setAllSitesViaWebVpn(credentialStore.allSitesViaWebVpn)
        // 后台任务复用这一份，别另起一个抢同一批 cookie 文件
        com.xjtu.toolbox.auth.SessionManager.active = sessionManager
        // 注册所有业务子系统
        with(sessionManager) {
            register(com.xjtu.toolbox.auth.JwxtSession())
            register(com.xjtu.toolbox.auth.JwappSession())
            register(com.xjtu.toolbox.auth.YwtbSession())
            register(com.xjtu.toolbox.auth.LibrarySession())
            register(com.xjtu.toolbox.auth.LmsSession())
            register(com.xjtu.toolbox.auth.JiaocaiSession())
            register(com.xjtu.toolbox.auth.CouponSession())
            register(com.xjtu.toolbox.auth.DzpzSession())
            register(com.xjtu.toolbox.auth.VenueSession())
            register(com.xjtu.toolbox.auth.AttendanceSession())
            register(com.xjtu.toolbox.auth.CampusCardSession())
            register(com.xjtu.toolbox.auth.FitnessSession())
            register(com.xjtu.toolbox.auth.IclassfaceSession())
            register(com.xjtu.toolbox.auth.HelloSession())
            register(com.xjtu.toolbox.auth.GsteSession())
            register(com.xjtu.toolbox.auth.GmisSession())
            register(com.xjtu.toolbox.auth.JsSession())
            register(com.xjtu.toolbox.auth.QmsSession())
            register(com.xjtu.toolbox.auth.SsSession())
            // 冷启动还不知道在校内还是校外：跟随全局模式的站点等首次判定，直连站点不等
            unsettleAccessMode()
        }
        // 绑定 AccountManager 到 sessionManager + loginState
        accountManager.sessionManager = sessionManager
        accountManager.holder = loginState

        // 保活：定期预热常用站点，让服务端会话别因闲置被回收
        com.xjtu.toolbox.auth.SessionKeepAlive.sessionRefresher = {
            try {
                com.xjtu.toolbox.dev.DemoOptions.normalOperation {
                    sessionManager.warmUp(credentialStore.topSites(com.xjtu.toolbox.auth.SessionManager.WARM_SITES))
                }
            } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) {
                // 下一轮保活仍继续。
            }
        }

        // 一次性迁移旧单账号数据 → 首个 Account 命名空间
        val migrated = com.xjtu.toolbox.account.AccountMigration
            .runIfNeeded(application, accountStore, credentialStore)

        // 恢复激活账号身份（从 AccountStore，而非旧 CredentialStore 单值）
        // 先恢复身份，再补 fp，确保 ensureStableFpVisitorId 能正确读到当前 accountId 并同步内存态。
        restoreActiveAccount(migrated)

        // 设备指纹：仅当激活账号仍缺 fpVisitorId 时基于设备 + accountId 派生一个稳定值
        ensureStableFpVisitorId(migrated)
    }

    private fun restoreActiveAccount(migrated: com.xjtu.toolbox.account.Account?) {
        val active = migrated ?: accountStore.activeAccount()
        if (active != null) {
            // 用当前账号命名空间重建 backends（复用其磁盘 cookies）
            sessionManager.reconfigureForAccount(com.xjtu.toolbox.account.AccountContext.suffixFor(active.accountId))
            loginState.loadIdentityFromAccount(active)
        } else {
            // 无账号：保持默认 backends（匿名 _default），等用户登录
            com.xjtu.toolbox.account.AccountContext.activeAccountId = null
        }
    }

    private fun ensureStableFpVisitorId(migrated: com.xjtu.toolbox.account.Account?) {
        // 多账号模式下 fpVisitorId 存在 Account 记录里，按账号独立。
        // 仅当某账号缺 fp 时基于设备派生一个；迁移路径已在 AccountMigration 把旧 fp 带入。
        val active = migrated ?: accountStore.activeAccount() ?: return
        if (!active.fpVisitorId.isNullOrBlank()) return
        val androidId = try {
            android.provider.Settings.Secure.getString(
                getApplication<android.app.Application>().contentResolver,
                android.provider.Settings.Secure.ANDROID_ID
            ) ?: ""
        } catch (_: Exception) { "" }
        val seed = "android|${android.os.Build.MANUFACTURER}|${android.os.Build.MODEL}|$androidId|${active.accountId}"
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(seed.toByteArray()).toHex().take(32)
        accountStore.update(active.accountId) { it.copy(fpVisitorId = hash) }
        // 同步到当前内存态
        if (loginState.accountId == active.accountId) sessionManager.fpVisitorId = hash
        android.util.Log.d("FpVisitorId", "stable fp generated for account=${active.accountId}")
    }
}
