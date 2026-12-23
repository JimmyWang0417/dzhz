package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.util.redactBody
import com.xjtu.toolbox.util.redactUrl
import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import com.xjtu.toolbox.error.UserFacingFailure
import com.xjtu.toolbox.core.net.ReAuthCall
import com.xjtu.toolbox.core.net.SiteRequest
import com.xjtu.toolbox.network.asToolboxKtorClient

/**
 * 业务站点的会话基类。一个实例对应一个业务子系统（jwxt / jwapp / library / …），
 * 由 [SessionManager] 根据当前 access mode 动态绑定 [SessionBackend]。
 *
 * 职责范围：
 * 1. 发起 CAS 登录、提取本站局部 token，存于 [localToken]。
 * 2. 业务请求经 [executeWithReAuth] 入口：遇认证失效响应，自动 invalidate + 重认证 + 重放，上层透明。
 *
 * 子类抽象点：
 * - [runLogin]—建立 CAS session + 提取局部 token 的完整过程，并将 token 写入 [localToken]。
 * - [validateLogin]—轻量探活接口验证当前会话有效性。
 * - [decorateRequest]（可选）—为业务请求注入站点特有 header（Authorization / Synjones-Auth 等）。
 */
abstract class SiteSession(
    override val siteKey: String,
    override val siteName: String,
    /**
     * 该站点的域名/端口在校外是否物理不可达，必须经 WebVPN 代理才能连通。
     *
     * - `true`（默认）：域名或端口结构本身不对公网开放（如图书馆座位系统走非标准端口
     *   `rg.lib.xjtu.edu.cn:8086`），校外直连必然失败，[SessionManager.backendFor] 会
     *   跟随全局 [AccessMode] 检测结果切换 NORMAL/WEBVPN。
     * - `false`：该站点被硬编码永远绑定 [AccessMode.NORMAL]（直连原域名），不会走
     *   WebVPN 代理。**注意**：这不代表"校外一定可用"——若其域名当前仍仅限校内网络
     *   直连（历史上护网期间的常态），直连模式在校外依然会失败，需要连接校园官方
     *   VPN（操作系统层面，非本 App 的 WebVPN）或回到校园网。护网结束后部分域名
     *   （如 jwxt、lms）已放开公网直连，`false` 的站点在这类场景下才恰好校外可用，
     *   但这取决于学校当前的网络策略，并非本字段保证的行为。
     *   用户打开实验开关「校外全部经 WebVPN」时（[SessionManager.allSitesViaWebVpn]），
     *   `false` 的站点也跟随全局模式，校外经网关。
     */
    val mustUseWebVpn: Boolean = true,
) : SiteRequest {
    /** 由 SessionManager 经 [bind] 注入，随切网、切账号换绑。 */
    @Volatile var backend: SessionBackend? = null
        private set

    /** 换绑、清空、从快照恢复这几种状态切换互斥，保证 backend 与内存会话态对得上。 */
    private val stateLock = Any()

    /** 换绑代数，[bind] 一次加一。登录、探活跑完时代数变了，结果属于换绑前那一边，不能写回。 */
    @Volatile private var bindEpoch = 0L

    /** 当前 backend 的快照还没读过：换绑、[forget] 后为 true；恢复过、登录过或 [invalidateLogin] 后为 false。 */
    @Volatile private var restorePending = true

    /** 由 [SessionManager.register] 注入，用于报告凭据失效、弹 MFA、取凭据等跨站点动作。 */
    @Volatile var manager: SessionManager? = null

    /**
     * 已从 [SessionManager] 注销（插件站点停用/卸载，#631）。置位后任何快照写回都不再生效：
     * 注销时登录可能还在途，不拦的话登录完成时会把刚删掉的快照写回原 backend，
     * 重新启用插件的新实例又能从快照复活，违背「卸载后清除会话」。
     */
    @Volatile internal var unregistered: Boolean = false

    /**
     * 会话生命周期（CodeRabbit 八轮）：[markUnregistered] 时取消。登录流程经 [withLifecycle]
     * 派发——注销后登录流程在下一个挂起点被协作式取消，而不是让它跑完再把结果丢弃。
     */
    private val lifecycle = Job()

    /**
     * 在途业务请求登记表（CodeRabbit 八轮）：注销时统一 [okhttp3.Call.cancel]，
     * 正阻塞在 socket 上的请求会被 OkHttp 立即中止，而不是等响应回来才发现会话已注销。
     * 登记（含注销检查）在 [stateLock] 内一次完成，与置位严格互斥：要么登记前看到置位被拒，
     * 要么登记后必被 sweep 扫到——「检查通过后注销再派发」的窗口不存在。
     */
    private val inFlightCalls = ConcurrentHashMap<okhttp3.Call, Unit>()

    /**
     * 在 [lifecycle] 下执行会话网络工作（目前用于登录流程）：注销后调用立即失败，
     * 执行中被注销则在下一个挂起点取消。取消一律映射成 [AuthExpiredException]——对调用方
     * 语义是「站点已注销」，不是协程取消；调用方自身的取消照常传播（未注销时原样抛出）。
     *
     * 双向取消的实现：包裹任务的 job 既挂调用方（coroutineScope 的结构化父子），
     * 又经 [Job.invokeOnCompletion] 挂 [lifecycle]——任一侧取消都会中止块内执行。
     */
    private suspend fun <T> withLifecycle(block: suspend () -> T): T =
        try {
            coroutineScope {
                val self = coroutineContext[Job]!!
                val watcher = lifecycle.invokeOnCompletion { cause ->
                    self.cancel(
                        cause as? CancellationException
                            ?: CancellationException("SiteSession lifecycle cancelled", cause),
                    )
                }
                try {
                    withContext(Dispatchers.IO) { block() }
                } finally {
                    watcher.dispose()
                }
            }
        } catch (e: CancellationException) {
            if (unregistered) throw AuthExpiredException(siteName, "$siteName 站点已注销")
            throw e
        }

    /** 同站点串行保护：同一时刻仅一个 ensureLogin 流程进行。 */
    private val loginLock = Mutex()

    /** 本站点局部 token / sessionid 仓库。 */
    override val localToken: MutableMap<String, String> = ConcurrentHashMap()

    @Volatile var hasLogin: Boolean = false
        protected set

    /**
     * 登录代数：每次 runLogin 成功后自增。
     * [executeWithReAuth] 在发请求前记录代数，命中认证失效时若发现代数已前进
     * （其他并发请求已完成重登录），直接复用新会话重放，避免并发 401 触发
     * 「N 个请求 → N 次完整 CAS 登录」的踩踏（每次登录都要过 CasGate 限频，叠加即卡死）。
     * 外部也拿它判断一次调用里有没有真的发生登录（首页刷新据此决定要不要给统一认证留间隔）。
     */
    @Volatile var loginEpoch: Long = 0L
        private set

    /**
     * 上次「确认会话有效」的时刻（登录成功 / validate 通过）。
     * [VALIDATE_TTL_MS] 内的 ensureLogin 直接复用，不再重复探活。
     *
     * 为什么安全：探活只是**乐观预检**，不是安全边界——真正的兜底是 [executeWithReAuth]，
     * 它按响应判定认证失效并自动重登+重放。TTL 内会话若已失效，代价是一次重放，
     * 而不是失败。反之，无缓存时每次 ensureSite 都要多一个网络往返
     *（AgentTool 里 24 处调用、页面每次刷新都会命中），这是"处处变慢"的主因。
     */
    @Volatile private var lastValidatedAt: Long = 0L

    /**
     * 当前这次 [runLogin] 是否为「静默」流程（后台预热 / 保活）。
     * 为 true 时遇到需要用户参与的环节（MFA、图形验证码）必须**直接放弃**：
     * 不弹窗、不下发短信验证码——后台任务无权打扰用户，更不该替用户消耗短信配额。
     *
     * 只在 [loginLock] 保护的 runLogin 期间读写，故单站点内不存在竞态。
     */
    @Volatile protected var silentLogin: Boolean = false
        private set

    /**
     * 下一轮 [executeWithReAuth] / [sendWithReAuth] 触发的重认证是否走静默（#631，插件后台请求用）。
     * true 时需要 MFA/图形验证码直接抛错，不弹窗。请求发起方在调用前设置——同一会话的
     * 插件请求经互斥串行（PluginRuntime 侧），不会出现两个并发请求各要一种模式的竞态。
     */
    @Volatile var reAuthSilent: Boolean = false

    /** 当前 active backend 的 OkHttpClient。 */
    val client: OkHttpClient
        get() = backend?.client
            ?: error("SiteSession[$siteKey]: backend not bound")

    val currentAccessMode: AccessMode
        get() = backend?.accessMode ?: AccessMode.NORMAL

    /**
     * 在当前 backend 上完成一次完整登录流程：走 CAS 状态机 + 提取本站点局部 token 并存入 [localToken]。
     * 子类一般会实例化 [XJTULogin]（复用 [SessionBackend.cookieJar]），遇 MFA 状态
     * 调用 [SessionManager.verifyMfaWithUser] 等待 UI 输入。
     */
    @Throws(IOException::class)
    protected abstract suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?)

    /**
     * 用轻量接口探测当前会话有效性。
     * 抛 IOException 表示网络错（保留现状）；返回 false 表示明确失效，由 [executeWithReAuth] 重认证；
     * null 表示本站没有探活手段，照常信任但不算确认过（不给快照续期）。
     */
    @Throws(IOException::class)
    protected open suspend fun validateLogin(): Boolean? = null

    /**
     * 业务层的「疑似过期」确认探针（如 legacy 接口靠失败文案猜登录失效时用）：
     * true=会话其实有效（按普通业务失败处理，别触发整页退出重登），false=确认失效，null=本站无探活手段。
     */
    suspend fun probeSessionValid(): Boolean? = validateLogin()

    /** 为业务请求注入本站 header（默认不注入）。 */
    open fun decorateRequest(builder: Request.Builder): Request.Builder = builder

    /** 判断响应是否表示认证失效（401 / CAS 登录页 / Safety Verify）。子类可根据业务返回格式重写。 */
    open fun isAuthFailureResponse(response: Response, bodyPreview: String?): Boolean {
        if (response.code == 401 || response.code == 403) return true
        if (XJTULogin.isCasLoginUrl(response.request.url) || WebVpnUtil.isLoginLanding(response.request.url)) return true
        if (bodyPreview != null) return XJTULogin.isAuthFailureResponse(bodyPreview)
        return false
    }

    /**
     * 确保本站点处于可用认证态：已登录且 validate 通过则直接复用，否则走 [runLogin]。
     * 密码全局失效状态下立即抛 [PasswordInvalidatedException]，避免重复错密请求被服务端封号。
     */
    @Throws(IOException::class)
    suspend fun ensureLogin(
        username: String,
        password: String,
        force: Boolean = false,
        staleEpoch: Long = -1L,
        userInitiated: Boolean = false,
        silent: Boolean = false,
        /**
         * 发起方观察到凭据时的账号代数（CodeRabbit 三轮）：调用方传入后，等锁、探活、
         * 真正 runLogin 之前发现账号已切换就立即抛 [AccountSwitchedException]，
         * 保证传入的凭据只可能登录进它所属的那个账号的会话。
         */
        accountEpoch: Long? = null,
    ) {
        checkSessionGuard()
        // 凭据属于哪个账号代数：调用方没传就按进门这一刻算。不能等到后面（等 WebVPN、等锁、探活之后）
        // 才记——那时可能已经切了号，记下的是新账号的代数，旧账号的密码就会被放进新账号的会话里
        val expectedEpoch = accountEpoch ?: AccountContext.switchEpoch
        // 快路径：会话新鲜且非强制时，连 manager 的各项检查与 WebVPN 网关确认都不必做。
        if (!force && hasLogin && isFresh()) return

        val mgr = manager
        try {
            mgr?.checkPasswordValid()
            // 失败冷却只约束后台/自动路径。用户主动点功能时被 60 秒冷却挡住，
            // 表现就是"点了没反应"，而防刷已由 CasGate 的失败退避+全局串行覆盖。
            if (!userInitiated) mgr?.checkLoginCooldown(siteKey, siteName)
        } catch (e: Exception) {
            AuthTrace.error("[$siteKey] 登录前检查（密码/冷却）", e)
            throw e
        }
        // 校内外还没判定完时，跟随全局模式的站点先等：按旧模式去连校内地址，校外会白等到连接超时
        if (mgr?.followsAccessMode(this) ?: mustUseWebVpn) mgr?.awaitAccessMode()
        checkSessionGuard()
        if (currentAccessMode == AccessMode.WEBVPN) {
            mgr?.ensureWebVpnLogin(foreground = !silent)
        }
        // 探活 / 登录途中可能换绑（切网、切账号、切换「校外全部经 WebVPN」）：bind() 会清空内存会话态，
        // 旧 backend 的结论一律丢弃，并在释放登录锁后针对当前绑定重试，不让本次调用误报成功（CodeRabbit）。
        while (true) {
        var rebindRetry = false
        loginLock.withLock {
            checkSessionGuard()
            // 传入凭据所属账号的代数校验：排队等锁期间切了账号，旧凭据绝不能登进新账号的会话
            if (AccountContext.switchEpoch != expectedEpoch) {
                throw AccountSwitchedException(siteName)
            }
            val bound = backend
            val boundEpoch = bindEpoch
            fun rebound() = bindEpoch != boundEpoch
            withContext(Dispatchers.IO) { restoreIfNeeded(bound, boundEpoch) }
            checkSessionGuard()
            // 等锁期间别人可能刚登完，再判一次新鲜度，避免排队者逐个重复探活。
            if (!force && hasLogin && isFresh()) return
            // 防踩踏：force 调用方若传入其观察到失效时的代数，而等锁期间其他协程
            // 已完成一轮新登录（代数前进），则直接复用，不再重复走完整 CAS。
            if (force && staleEpoch >= 0 && hasLogin && loginEpoch > staleEpoch) {
                Log.d(TAG, "[$siteKey] re-login skipped: epoch advanced ($staleEpoch -> $loginEpoch)")
                return
            }
            if (!force && hasLogin) {
                try {
                    val valid = withContext(Dispatchers.IO) { checkSessionGuard(); validateLogin() }
                    checkSessionGuard()
                    if (valid != false) {
                        // 探活途中换了绑：结论属于另一边，丢弃并对当前绑定重试
                        if (rebound()) {
                            rebindRetry = true
                            return@withLock
                        }
                        lastValidatedAt = elapsedRealtimeMs()
                        // 真探过才给快照续期（同时保存探活时刷新的令牌）；
                        // 没探活的只在登录时存，年龄上限对它们就是会话年龄
                        if (valid == true) saveSnapshot(bound)
                        return
                    }
                    // 探活失败：在同一把锁里确认代数没变再作废。探活途中换过绑（如切换「校外全部经 WebVPN」
                    // 重绑）的话，结论属于旧 backend，丢弃这次失效结果，别删掉当前 backend 的快照。
                    val reboundOnFailure = synchronized(stateLock) {
                        if (rebound()) {
                            true
                        } else {
                            invalidateLogin()
                            false
                        }
                    }
                    if (reboundOnFailure) {
                        rebindRetry = true
                        return@withLock
                    }
                } catch (e: IOException) {
                    Log.w(TAG, "[$siteKey] validate IOException, keep valid: ${e.message}")
                    manager?.recordDiagnostic("WARN", siteKey, "会话探活网络异常，暂时复用现有状态：${e.message ?: e.javaClass.simpleName}")
                    if (rebound()) {
                        rebindRetry = true
                        return@withLock
                    }
                    return
                }
            } else {
                invalidateLogin()
            }
            // 排队等锁期间，前一个拿锁的可能刚登失败进了冷却（或判定密码失效）：拿到锁、真要登之前再查一次。
            // 否则多个后台请求同时失效时，会一个接一个重登、一个接一个等满超时
            mgr?.checkPasswordValid()
            if (!userInitiated) mgr?.checkLoginCooldown(siteKey, siteName)
            // 登录途中切了账号，这轮登录属于旧账号：token 不能留给新账号，失败也不能记到新账号头上
            val epoch = AccountContext.switchEpoch
            fun switched() = AccountContext.switchEpoch != epoch
            // 先捕获 backend 再校验代数，两者一致才允许 runLogin 用这份 backend（CodeRabbit 七轮核）：
            // 若先校验后捕获，切号（reconfigureForAccount 会 bind 新账号的 backend）可能插进中间，
            // A 的凭据就会落在 B 的 backend 上；先捕获的话，切号要么让校验拒绝，要么 runLogin
            // 仍然用捕获时的旧账号 backend，凭据与 backend 必然同源。
            val boundBackend = backend
            if (AccountContext.switchEpoch != expectedEpoch) {
                throw AccountSwitchedException(siteName)
            }
            try {
                silentLogin = silent
                // 注销后不再启动登录（CodeRabbit 八轮）：与 markUnregistered 同锁互斥的检查
                // 紧贴派发；检查后到 runLogin 首个网络调用之间若发生注销，withLifecycle
                // 会在下一个挂起点取消整个登录流程，而不是让它跑完再丢弃结果。
                withLifecycle {
                    checkSessionGuard()
                    synchronized(stateLock) {
                        if (unregistered) throw AuthExpiredException(siteName, "$siteName 站点已注销")
                    }
                    runLogin(username, password, boundBackend)
                }
                checkSessionGuard()
                if (switched()) throw AccountSwitchedException(siteName)
                // 注销检查与登录状态提交放在与 markUnregistered 相同的 stateLock 内一次完成
                // （CodeRabbit 七轮核 #5657）：注销先完成则提交看到置位并丢弃；提交先完成则
                // 注销在其后，入口检查与快照屏障兜底——「检查通过后注销再提交」的窗口不存在。
                // rebound 的检查也一并入锁，与 bind()（持同一把锁）严格互斥。
                val denied = synchronized(stateLock) {
                    when {
                        unregistered -> {
                            forget()   // stateLock 重入
                            "unregistered"
                        }
                        rebound() -> {
                            // 登录途中切了网：这轮会话属于换绑前那一边，这边不认，下次按这边的快照来
                            forget()
                            "rebound"
                        }
                        else -> {
                            hasLogin = true
                            loginEpoch++
                            null
                        }
                    }
                }
                if (denied == "unregistered") {
                    Log.d(TAG, "[$siteKey] login finished after unregister, dropped")
                    return
                }
                if (denied == "rebound") {
                    Log.d(TAG, "[$siteKey] login finished after rebind, dropped")
                    rebindRetry = true
                    return@withLock
                }
                lastValidatedAt = elapsedRealtimeMs()
                saveSnapshot(bound)
                manager?.clearLoginFailure(siteKey)
                Log.d(TAG, "[$siteKey] login ok (mode=${currentAccessMode.key})")
                manager?.recordDiagnostic("INFO", siteKey, "登录成功（${currentAccessMode.key}）")
            } catch (e: IOException) {
                // 取消打断的请求也抛 IOException，不算登录失败；切过号的话先清掉旧账号的 token
                if (switched()) forget()
                currentCoroutineContext().ensureActive()
                if (switched()) {
                    forget()
                    manager?.recordDiagnostic("INFO", siteKey, "登录途中切换了账号，本次登录作废")
                    throw e as? AccountSwitchedException ?: AccountSwitchedException(siteName)
                }
                // 会话被注销掐掉的登录不算登录失败：不进冷却、不上报（withLifecycle 的取消映射）
                if (e is AuthExpiredException) throw e
                if (e is PasswordInvalidatedException) {
                    manager?.reportPasswordInvalidated(siteKey, siteName)
                    throw e
                }
                AuthTrace.error("[$siteKey] runLogin(silent=$silent)", e)
                // 用户自己取消验证不算登录失败，不进冷却
                if (e is MfaCancelledException) throw e
                manager?.reportLoginFailure(siteKey)
                manager?.recordDiagnostic("ERROR", siteKey, "登录失败：${e.message ?: e.javaClass.simpleName}")
                throw e
            } catch (e: Exception) {
                if (e is StaleSessionOperation || switched() || rebound()) forget()
                if (e !is kotlinx.coroutines.CancellationException) AuthTrace.error("[$siteKey] runLogin(silent=$silent) 非 IO 异常", e)
                throw e
            } finally {
                silentLogin = false
            }
        }
        if (!rebindRetry) return
        // 已释放登录锁：按当前绑定（可能已换到另一侧 backend）重新确认访问模式与网关会话后重试
        checkSessionGuard()
        if (AccountContext.switchEpoch != expectedEpoch) throw AccountSwitchedException(siteName)
        if (mgr?.followsAccessMode(this) ?: mustUseWebVpn) mgr?.awaitAccessMode()
        checkSessionGuard()
        if (currentAccessMode == AccessMode.WEBVPN) {
            mgr?.ensureWebVpnLogin(foreground = !silent)
        }
        }
    }

    /** 会话近期确认有效：现在用它取数不会触发登录。首页下拉 / 返回刷新据此决定能不能提前取（不为刷新去登录）。 */
    val recentlyValidated: Boolean get() = isFresh()

    /** 会话是否处于「近期确认有效」窗口内。 */
    private fun isFresh(): Boolean {
        val age = elapsedRealtimeMs() - lastValidatedAt
        return age in 0 until VALIDATE_TTL_MS
    }

    /** 本站点会话已失效：清内存状态、删掉当前 backend 下的快照，不动共享 cookies。 */
    fun invalidateLogin() {
        synchronized(stateLock) {
            resetState()
            restorePending = false
            backend?.snapshots?.remove(siteKey)
        }
    }

    /** 只清内存状态，快照留着：切账号时用，下次 [ensureLogin] 从当前 backend 的快照恢复。 */
    fun forget() {
        synchronized(stateLock) {
            resetState()
            restorePending = true
        }
    }

    /** 换绑 backend（切网、切账号）：换掉内存状态，两边的快照都留着，下次 [ensureLogin] 恢复新 backend 的。 */
    internal fun bind(target: SessionBackend) {
        synchronized(stateLock) {
            if (target === backend) return
            backend = target
            bindEpoch++
            ktorClient = null   // 旧的包着旧 backend 的 OkHttp（Cookie/拦截器），只丢引用不 close
            resetState()
            restorePending = true
        }
    }

    private fun resetState() {
        hasLogin = false
        lastValidatedAt = 0L
        localToken.clear()
    }

    /**
     * 冷启动或换绑后第一次用：从快照恢复成「已登录、待确认」，接下来按常规探活（没写探活的直接信任，
     * 靠快照的年龄上限和 [executeWithReAuth] 兜底）。读盘期间换了绑就作废。
     */
    private fun restoreIfNeeded(target: SessionBackend?, epoch: Long) {
        if (target == null || !restorePending) return
        val tokens = runCatching { target.snapshots.load(siteKey) }.getOrNull()
        synchronized(stateLock) {
            if (bindEpoch != epoch || !restorePending) return
            restorePending = false
            if (tokens == null || hasLogin) return
            localToken.putAll(tokens)
            hasLogin = true
            lastValidatedAt = 0L
        }
        Log.d(TAG, "[$siteKey] restored from snapshot (mode=${target.accessMode.key})")
    }

    private fun saveSnapshot(target: SessionBackend?) {
        // 检查与写回要在 stateLock 内一次完成：unregister 在同一把锁里置位，两边互斥（CodeRabbit 二轮）
        synchronized(stateLock) {
            if (unregistered) return
            target?.snapshots?.save(siteKey, HashMap(localToken))
        }
    }

    /**
     * 注销置位：先在 [stateLock] 内置位（之后的快照写回、请求登记、登录启动都不再生效），
     * 再取消生命周期（掐掉登录流程）并 sweep 在途请求（[okhttp3.Call.cancel] 中止阻塞中的
     * socket 读写）。置位必须先行：sweep 与登记不共锁，后登记的调用靠置位检查拒绝。
     */
    internal fun markUnregistered() {
        synchronized(stateLock) { unregistered = true }
        lifecycle.cancel()
        inFlightCalls.keys.forEach { runCatching { it.cancel() } }
    }

    /**
     * 业务请求统一入口。命中认证失效响应时自动 invalidate + 重认证 + 重放一次。
     * 重放仍失败抛 [AuthExpiredException]。调用方传入的 request 无需预注 header—— [decorateRequest] 负责补齐。
     *
     * [followRedirects] = false 时**不跟随重定向**（3xx 原样回给调用方，由它自己逐跳判）。
     * 只有「URL 来自不可信输入、但请求由这台机器发出」的那类取数用它（教材封面，见 #597）：
     * 默认跟随的话，一个合法主机的 302 就能把请求带到任意地方。派生 client 走 `newBuilder()`，
     * 连接池 / 拦截器（含 WebVPN 改写）与 [client] 是同一套，只是关闭了跟随。
     */
    @Throws(IOException::class, AuthExpiredException::class)
    suspend fun executeWithReAuth(
        request: Request,
        retried: Boolean = false,
        followRedirects: Boolean = true,
        /**
         * 请求发起时的账号代数（CodeRabbit 三轮）：整个「请求 → 重认证 → 重放」过程
         * 都绑定在发起账号上，中途切号立即抛 [AccountSwitchedException]，绝不拿新账号
         * 的凭据重登并重放旧请求。null = 不校验（内置 UI 调用方的既有行为）。
         */
        accountEpoch: Long? = null,
    ): Response {
        // 已注销的会话不再执行任何请求：unregister 后残留的运行时调用直接报失效
        if (unregistered) throw AuthExpiredException(siteName, "$siteName 站点已注销")
        // 先捕获 client 再校验代数，之后只用捕获值：校验后才切号的话请求仍走发起账号的 cookie 仓库，
        // 不会以新账号身份执行旧请求
        val boundClient = client
        if (accountEpoch != null && AccountContext.switchEpoch != accountEpoch) {
            throw AccountSwitchedException(siteName)
        }
        val epochBefore = loginEpoch
        val response = try {
            withContext(Dispatchers.IO) {
                checkSessionGuard()
                val finalRequest = decorateRequest(request.newBuilder()).build()
                val callClient = if (followRedirects) boundClient else boundClient.newBuilder()
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .build()
                val call = callClient.newCall(finalRequest)
                // 登记与注销检查在同一把 stateLock 内一次完成（CodeRabbit 八轮）：入口检查
                // 通过后、真正派出请求前，可能发生注销——在这里（持锁）复查并登记。
                // markUnregistered 先持锁置位再 sweep 登记表：登记后注销必被 cancel，
                // 注销后登记必先被置位拒绝，两端不会漏。
                synchronized(stateLock) {
                    if (unregistered) throw AuthExpiredException(siteName, "$siteName 站点已注销")
                    // 装饰之后再核一次账号代数：入口校验后才切号的话，装饰可能已附上新账号的令牌，
                    // 这时不能再借发起账号的 client 派出去（重放同样走这里）
                    if (accountEpoch != null && AccountContext.switchEpoch != accountEpoch) {
                        throw AccountSwitchedException(siteName)
                    }
                    inFlightCalls[call] = Unit
                }
                try {
                    call.execute()
                } finally {
                    inFlightCalls.remove(call)
                }
            }
        } catch (e: IOException) {
            // 在途请求被注销 sweep 掐掉时 execute 抛 IOException("Canceled")：映射回注销语义
            if (unregistered) throw AuthExpiredException(siteName, "$siteName 站点已注销")
            throw e
        }

        try {
            checkSessionGuard()
        } catch (e: StaleSessionOperation) {
            response.close()
            throw e
        }

        // 只对文本类响应做预览。二进制流（PDF/图片/附件下载）不可能是 CAS 登录页，
        // 却要为此多拷贝+解码 8KB —— 下载路径上白白多一次缓冲。
        val bodyPreview = if (isTextualResponse(response)) {
            withContext(Dispatchers.IO) {
                try { response.peekBody(8192).string() } catch (_: Exception) { null }
            }
        } else null

        if (!isAuthFailureResponse(response, bodyPreview)) {
            // 响应交回调用方前再校验一次账号代数（CodeRabbit 六轮）：请求派发或执行期间
            // 发生了换绑/切号的话，这份响应（可能来自换绑后的 client）不再回给插件
            if (accountEpoch != null && AccountContext.switchEpoch != accountEpoch) {
                withContext(Dispatchers.IO) { response.close() }
                throw AccountSwitchedException(siteName)
            }
            // 上面只在 IO 上预读了前 8KB；调用方多在主线程协程里接着读 body，超过 8KB 的那段就成了主线程
            // 网络读，被 StrictMode 拦下（全校课程查询一页就超）。文本响应在这里整份读进内存再交出去
            return if (bufferable(response)) withContext(Dispatchers.IO) { buffered(response) } else response
        }

        // 判成"认证失效"时必须留下判据：到底是 401/403，还是响应体被识别成了 CAS 登录页。
        // 只打一句 "auth failure" 的话，遇到误判（业务接口返回 403 但会话其实是好的）
        // 根本无从分辨——教务学期列表接口就是这么被卡住的。
        val failedUrl = WebVpnUtil.getOriginalUrl(response.request.url.toString())
            ?: response.request.url.toString()
        // 路径是判据（哪个接口），敏感的只在参数里，去掉参数即可
        val failure = "[$siteKey] auth failure (retried=$retried): code=${response.code} path=${failedUrl.substringBefore('?')} " +
            "title=${bodyPreview?.let { Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }.redactBody(80)} " +
            "preview=${bodyPreview.redactBody(160)}"
        Log.w(TAG, failure)
        AuthTrace.write("WARN", AuthTrace.redact(failure, 400))
        // 403 这类错误页的正文是判据（「无权访问」还是 WAF 拦截），去掉标签后记一段；响应头只记名字
        val pageText = bodyPreview?.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")?.replace(Regex("<[^>]+>"), " ")
        AuthTrace.write(
            "WARN",
            "[$siteKey] 失效页正文：${AuthTrace.redact(pageText, 400)} | 响应头：${response.headers.names().joinToString(",")}",
        )
        withContext(Dispatchers.IO) { response.close() }
        // 被网关打回登录前页：网关会话死了，重登前得先让网关续上，不能再信它的新鲜窗口。
        // 不跟随重定向的调用（插件 siteRequest）里，网关登录页在 Location 上而不是
        // response.request.url（那是业务站），两处都要查；相对 Location（如 "/login"）
        // 要先按请求 URL 解析成绝对地址再判，否则匹配不上网关主机（CodeRabbit 七轮核）。
        val gatewayLanding = isGatewayLanding(response.request.url, response.headers["Location"])
        if (gatewayLanding) backend?.markWebVpnStale()
        if (retried) throw AuthExpiredException(siteName, "$siteName 登录态已失效")
        Log.w(TAG, "[$siteKey] auth failure, invalidate and re-login")
        manager?.recordDiagnostic("WARN", siteKey, "业务请求认证失效，准备重认证并重放请求")
        val mgr = manager ?: throw AuthExpiredException(siteName)
        // 凭据与代数取原子快照（CodeRabbit 五轮）：两者必然同属一个账号
        val (creds, currentEpoch) = mgr.credentialsWithEpoch()
            ?: throw AuthExpiredException(siteName, "未配置凭据")
        // 请求进行中切了账号：重认证绝不能用新账号凭据重放旧请求，直接报错回给调用方
        if (accountEpoch != null && currentEpoch != accountEpoch) {
            throw AccountSwitchedException(siteName)
        }
        // 不在锁外 invalidate（会误伤并发协程刚建立的新会话），
        // 由 ensureLogin 依据代数决定是复用还是真正重登录。
        ensureLogin(creds.first, creds.second, force = true, staleEpoch = epochBefore, silent = reAuthSilent || currentCoroutineContext()[SilentReAuth] != null, accountEpoch = currentEpoch)
        return executeWithReAuth(request, retried = true, followRedirects = followRedirects, accountEpoch = accountEpoch)
    }

    /** 站点会话的 Ktor 形状出口。惰性建、**永不 close**（见 [com.xjtu.toolbox.network.asToolboxKtorClient] 的 KDoc：
     *  它会从 [client] 派生一个 OkHttpClient，而 okhttp 的 Dispatcher 是共用的，关掉会把全局网络一块儿打死）。 */
    @Volatile private var ktorClient: io.ktor.client.HttpClient? = null

    private val ktor: io.ktor.client.HttpClient
        get() = ktorClient ?: synchronized(this) {
            ktorClient ?: client.asToolboxKtorClient().also { ktorClient = it }
        }

    /** [decorateRequest] 的 Ktor 对应物。 */
    open fun decorateKtorRequest(builder: io.ktor.client.request.HttpRequestBuilder): io.ktor.client.request.HttpRequestBuilder = builder

    /** [isAuthFailureResponse] 的 Ktor 对应物，默认复刻基类 okhttp 版的三条判断： 401/403 → CAS 登录页 URL → 响应体像登录页。 */
    open fun isAuthFailureReply(reply: com.xjtu.toolbox.core.net.KtorReply): Boolean {
        if (reply.status == 401 || reply.status == 403) return true
        if (WebVpnUtil.isLoginLanding(reply.finalUrl)) return true
        return reply.peek?.let { XJTULogin.isAuthFailureResponse(it) } ?: false
    }

    /** Ktor 形状的业务请求出口—— [executeWithReAuth] 的等价物，区别只是不带 okhttp 类型。 */
    @Throws(IOException::class, AuthExpiredException::class)
    override suspend fun sendWithReAuth(
        request: io.ktor.client.request.HttpRequestBuilder.() -> Unit,
    ): com.xjtu.toolbox.core.net.KtorReply {
        val epochBefore = loginEpoch
        checkSessionGuard()
        val result = ReAuthCall(ktor).execute(
            block = { decorateKtorRequest(this); request() },
            isAuthFailure = { isAuthFailureReply(it) },
            onAuthFailureDetected = { reply ->
                // 判据日志：只打一句 auth failure 的话，遇到误判（业务 403 但会话是好的）无从分辨。
                // 与旧出口同一格式，方便日志对比。
                val failedUrl = WebVpnUtil.getOriginalUrl(reply.finalUrl) ?: reply.finalUrl
                Log.w(
                    TAG,
                    "[$siteKey] auth failure: code=${reply.status} url=$failedUrl " +
                        "preview=${reply.peek?.take(160)?.replace("\n", " ")}",
                )
            },
            onAuthFailure = { reply ->
                checkSessionGuard()
                // 被网关打回登录前页：网关会话死了，重登前得先让网关续上，不能再信它的新鲜窗口
                if (WebVpnUtil.isLoginLanding(reply.finalUrl)) backend?.markWebVpnStale()
                Log.w(TAG, "[$siteKey] auth failure, invalidate and re-login")
                manager?.recordDiagnostic("WARN", siteKey, "业务请求认证失效，准备重认证并重放请求")
                val mgr = manager ?: throw AuthExpiredException(siteName)
                val (creds, accountEpoch) = mgr.credentialsWithEpoch() ?: throw AuthExpiredException(siteName, "未配置凭据")
                // 不在锁外 invalidate（会误伤并发协程刚建立的新会话），
                // 由 ensureLogin 依据代数决定是复用还是真正重登录。
                ensureLogin(
                    creds.first, creds.second, force = true, staleEpoch = epochBefore, silent = reAuthSilent || currentCoroutineContext()[SilentReAuth] != null,
                    accountEpoch = accountEpoch,
                )
            },
            beforeSend = ::checkSessionGuard,
            onRepeatFailure = { throw AuthExpiredException(siteName, "$siteName 登录态已失效") },
        )
        try {
            checkSessionGuard()
        } catch (e: StaleSessionOperation) {
            result.discard()
            throw e
        }
        return result
    }

    /** Content-Type 是否属于「可能是登录页/JSON 错误」的文本类型。缺省无 CT 时按文本处理（保守）。 */
    /**
     * 交回前整份读进内存的响应：明确标了文本类型、不是流（`text/event-stream`）、也没声明超大。
     * 没写 Content-Type 的不算——可能是附件下载，照旧交给调用方自己流式读。
     */
    private fun bufferable(response: Response): Boolean {
        val ct = response.header("Content-Type")?.lowercase() ?: return false
        if ("event-stream" in ct) return false
        if (response.body.contentLength() > MAX_BUFFERED_BODY) return false
        return isTextualResponse(response)
    }

    /** 把 body 读完、连接放回池里，换成内存里的同一份内容。读失败照常抛给调用方（同它自己读 body 时一样）。 */
    private fun buffered(response: Response): Response {
        val body = response.body
        val bytes = try {
            body.bytes()
        } catch (e: IOException) {
            response.close()
            throw e
        }
        return response.newBuilder().body(bytes.toResponseBody(body.contentType())).build()
    }

    private fun isTextualResponse(response: Response): Boolean {
        val ct = response.header("Content-Type")?.lowercase() ?: return true
        // docx/pptx/xlsx（vnd.openxmlformats-officedocument.*）、odt 等类型名里也带 xml、text，但它们是二进制附件
        if ("officedocument" in ct || "opendocument" in ct) return false
        return "json" in ct || "html" in ct || "text" in ct || "xml" in ct || "javascript" in ct
    }

    /**
     * 判「这次响应是不是网关打回登录前页」：
     * 响应 URL 本身是网关登录页，或 Location 头指向网关登录页——相对地址（如 "/login"）
     * 先按请求 URL resolve 成绝对地址再判（CodeRabbit 七轮核）。判据本体在文件顶层
     * [isGatewayLanding]，jvmTest 直测。
     */
    private fun gatewayLanding(response: Response): Boolean =
        isGatewayLanding(response.request.url, response.headers["Location"])

    companion object {
        private const val TAG = "SiteSession"
        /** 整份缓冲的上限：比这大的文本（声明了长度的）照旧流式交出。 */
        private const val MAX_BUFFERED_BODY = 8L * 1024 * 1024

        /**
         * 会话新鲜度窗口。窗口内跳过探活往返；失效由 [executeWithReAuth] 兜底自愈。
         * 预热（[SessionManager.warmUp]）在冷启动、回前台时把常用站点确认进这个窗口。
         */
        private const val VALIDATE_TTL_MS = 5 * 60_000L
    }
}

/**
 * 判「响应是不是网关打回登录前页」（纯判据，jvmTest 直测）：
 * 响应 URL 本身是网关登录页，或 Location 头指向网关登录页——相对地址（如 "/login"）
 * 先按请求 URL resolve 成绝对地址再判，否则匹配不上网关主机（CodeRabbit 七轮核）。
 */
internal fun isGatewayLanding(requestUrl: okhttp3.HttpUrl, locationHeader: String?): Boolean =
    WebVpnUtil.isLoginLanding(requestUrl) ||
        locationHeader?.let { requestUrl.resolve(it) }?.let { WebVpnUtil.isLoginLanding(it) } == true

/**
 * 本账号凭据明确无效时抛出。
 * SessionManager 接收此异常后设置全局失效状态，阻断其余站点同一账号的后续登录尝试。
 *
 * 下面四个异常都实现 `UserFacingFailure`：message 是给用户看的中文短句，界面原样显示
 * （文案口径只在 :core 的 `error/FriendlyError.kt` 一处）。父类型保持 `java.io.IOException`
 * 不变 —— 站点层是按 IOException 记「本次登录失败、进冷却」的。
 */
class PasswordInvalidatedException(
    val siteName: String = "",
    message: String = "账号或密码无效",
) : IOException(message), UserFacingFailure

/** 用户在短信验证码弹窗里点了取消（或等待超时）。 */
class MfaCancelledException(val siteName: String) : IOException("${siteName}的登录验证已取消"), UserFacingFailure

/** 登录还没完成就切换了账号，这次登录已作废。 */
class AccountSwitchedException(val siteName: String) : IOException("已切换账号，${siteName}的登录已取消"), UserFacingFailure

class LoginCooldownException(
    val siteName: String,
    val retryAfterSeconds: Long,
) : IOException("${siteName}登录刚刚失败，请 ${retryAfterSeconds} 秒后再试"), UserFacingFailure
