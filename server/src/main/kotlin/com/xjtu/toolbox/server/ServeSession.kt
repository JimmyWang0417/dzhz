package com.xjtu.toolbox.server

import com.xjtu.toolbox.auth.toCoreAccountType
import com.xjtu.toolbox.auth.toXjtuLoginAccountType
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.freshRsaPublicKey
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AttendanceSession
import com.xjtu.toolbox.auth.CampusCardSession
import com.xjtu.toolbox.auth.CampusProbe
import com.xjtu.toolbox.auth.CouponSession
import com.xjtu.toolbox.auth.DzpzSession
import com.xjtu.toolbox.auth.FitnessSession
import com.xjtu.toolbox.auth.GmisSession
import com.xjtu.toolbox.auth.GsteSession
import com.xjtu.toolbox.auth.IclassfaceSession
import com.xjtu.toolbox.auth.JiaocaiSession
import com.xjtu.toolbox.auth.JsSession
import com.xjtu.toolbox.auth.JwappSession
import com.xjtu.toolbox.auth.JwxtSession
import com.xjtu.toolbox.auth.LibrarySession
import com.xjtu.toolbox.auth.LmsSession
import com.xjtu.toolbox.auth.MfaRequest
import com.xjtu.toolbox.auth.QmsSession
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.VenueSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.YwtbSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.UserFacingFailure
import com.xjtu.toolbox.platform.JvmCredentialStore
import com.xjtu.toolbox.server.l10n.ServerStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 一次登录尝试的结果（[ServeSession.login] 的返回值 → `/api/session/login` 的响应）。 */
sealed interface LoginOutcome {

    /** 成功 —— 也包含「本来就已经登录」（幂等：再登一次不会把已有会话搅掉）。 */
    data object Success : LoginOutcome

    /** 另一次登录正在跑（含挂起的短信二验）⇒ HTTP 409。 */
    data object Busy : LoginOutcome

    /** 没登上去。 */
    data class Failed(val message: String, val retryable: Boolean) : LoginOutcome
}

/** serve 进程的会话装配：`:data` 的 [SessionManager] + 落盘凭据 + MFA 宿主。 */
class ServeSession(private val credentials: JvmCredentialStore = JvmCredentialStore()) {

    /** 会话管家：站点注册中心、站点级 60 秒冷却、MFA 状态机宿主。 */
    val sessionManager: SessionManager = SessionManager().apply {
        // 只注册 serve 模式**能取数**的站点（与 `:desktop` 的 `DesktopAuth` 同一个清单）：
        // 其余站点的类与它们的 `*Login` 还在 `:app`，搬一个注册一个。
        register(LibrarySession())
        register(FitnessSession())
        // 教务：全校课表 / 成绩报表共用的站点。
        register(JwxtSession())
        // 研究生评教要的两个站点：gste（问卷）与 gmis（课程详情）。它们**只**服务研究生，
        // 本科账号登它们会失败 —— 所以登录那一步只是「尽力预热」（失败只记不抛）。
        register(GsteSession())
        register(GmisSession())
        register(CampusCardSession())
        // 智慧教室平台（`js`）：空闲教室的「实时状态」那一档进门时自己 ensure。
        // 它**不在** [SESSION_SITE_KEYS] 里（只有那一屏的一档要它，登录时没必要为它多走一趟 CAS）。
        register(JsSession())
        register(VenueSession())
        register(YwtbSession())
        // 成绩单（dzpz）有自己的独立登录（CAS OAuth2 `client_id=new9940`），登录时只尽力预热。
        register(DzpzSession())
        // 加餐券（`coupon`）：`/api/coupon/{list,detail}` 要它。同样是独立登录页
        // （`CouponLogin`：CAS OAuth2 `client_id=1596` → 开放平台 → 回 egc 换 `auth_token`）。
        register(CouponSession())
        // 考勤（`new_attendance`）：`/api/attendance/{terms,records}` 要它。它直连本科生业务站登录
        // （`AttendanceLogin`：入口 → CAS → 换业务令牌），不借别的站点会话。
        register(AttendanceSession())
        // 思源学堂（`lms`）：`/api/lms/{courses,activities,activity}` 要它。identity1 的 PKCE 授权码流程
        // 经统一认证换学堂会话（见 `LmsLogin`），不借别的站点会话。
        register(LmsSession())
        register(JiaocaiSession())
        // 移动教务（`jwapp`）：`/api/jwapp/scores` 要它；同一族的 `/api/jwapp/precise-scores` 要的是
        // **教务**（`jwxt`，上面的站点已经注册过）。它的登录链走开放平台 `appId=1370` 那一跳。
        register(JwappSession())
        // 人脸识别签到（`iclassface`）：`/api/iclassface/records` 要它。走 CAS OAuth2 `client_id=1543`
        // → 开放平台 `authorizesw` → 回本站种下 `PHPSESSID`（`mustUseWebVpn = true`，同上）。
        register(IclassfaceSession())
        // 学生评教（QMS）：`/api/jwxt/evaluations*` 要它；公网直连，不走 WebVPN。
        register(QmsSession())
        CampusProbe.attach(this)
    }

    /** 冷启动恢复后在后台判校内外（登录那一步是同步判的）。 */
    private val networkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** MFA 宿主的常驻挂载凭据。 */
    private val mfaHostKeepAlive: () -> Unit = sessionManager.attachMfaHost()

    /** 登录互斥（见类 KDoc 的「并发」）。 */
    private val loginMutex = Mutex()

    /** 「弹窗已经就绪」的去重锁 + 记号（同一个 [MfaRequest] 只取一次手机号）。 */
    private val mfaReadyMutex = Mutex()
    private var mfaReadyFor: MfaRequest? = null

    /** 静默恢复只尝试一次（成功或失败都不再重试，免得每个请求都去读盘）。 */
    private val restoreLock = Any()

    @Volatile
    private var restored = false

    /** 恢复进行中（只在持锁线程里读写）：restore 里绕回 [ensureRestored] 时别再进一次。 */
    private var restoring = false

    /** 「有身份」的真值（[authenticated] 读它）—— 与 `DesktopAuth.loggedIn` 同义。 */
    @Volatile
    private var loggedIn = false

    /** 有没有一个可用的会话 —— 「有身份」= 登录跑完了（或冷启动从落盘凭据恢复过）。 */
    val authenticated: Boolean
        get() {
            ensureRestored()
            return loggedIn
        }

    /** 当前挂起的 MFA 询问（没有就是 null）。浏览器侧轮询的就是它。 */
    val activeMfaRequest: MfaRequest? get() = sessionManager.activeMfaRequest.value

    /** 冷启动静默恢复：落盘凭据还在就直接进「已登录」态，不联网验证。 */
    fun ensureRestored() {
        if (restored) return
        synchronized(restoreLock) {
            if (restored || restoring) return
            // 恢复跑完再把 restored 置真：先置真的话，并发的另一个请求会跳过等待，
            // 读到还没更新的 loggedIn，误报未登录（#1013）。等待的请求卡在锁上，出锁时恢复已完成
            restoring = true
            try {
                runCatching { restore(credentials.load() ?: return) }
                    .onSuccess { loggedIn = true }
                    .onFailure {
                        sessionManager.recordDiagnostic("WARN", "session", "冷启动恢复失败，按未登录处理：${it.message}") // l10n-ignore
                    }
            } finally {
                restoring = false
                restored = true
            }
        }
    }

    /** 用这组凭据真登一次（走完整 CAS）。 */
    suspend fun login(username: String, password: String): LoginOutcome {
        if (authenticated) return LoginOutcome.Success

        // tryLock 而不是 lock：第二发立刻 409（见类 KDoc）。挂起的那一发可能正等验证码（150 秒）。
        if (!loginMutex.tryLock()) return LoginOutcome.Busy
        try {
            val user = username.trim()
            if (user.isEmpty() || password.isEmpty()) {
                return LoginOutcome.Failed(ServerStrings.current.loginMissingCredentials, retryable = false)
            }
            val suffix = AccountContext.suffixFor(user)
            val accountType = credentials.accountType
            AccountContext.activeAccountId = user
            AccountContext.activeAccountType = accountType.toCoreAccountType()
            sessionManager.reconfigureForAccount(suffix)
            // 用户亲手提交的：即使和原来一样也去统一认证实际验一次；刚验过又被拒的那一组闸门不会放行
            sessionManager.setCredentials(user, password, userConfirmed = true)
            sessionManager.accountType = accountType
            // 缓存过的设备指纹与 RSA 公钥要带进来：前者避免学校把它当成新设备（多一发短信），
            // 后者省掉 `GET https://login.xjtu.edu.cn/cas/jwt/publicKey` 那一枪。
            sessionManager.fpVisitorId = credentials.fpVisitorId
            sessionManager.cachedRsaKey = credentials.rsaPublicKey
            // 等短信这段时间里，账号管理那头可能已经切到别的账号（见 [adoptAccount]）：之后的收尾都不能再动当前账号
            val epoch = AccountContext.switchEpoch
            fun replaced() = AccountContext.switchEpoch != epoch || AccountContext.activeAccountId != user

            return try {
                // 用教务 + 一网通办验证凭据（与桌面、安卓同一判据）：这两个站校外也能直连。
                // 图书馆只在校内可达，不能当判据。userInitiated = true ⇒ 豁免站点级 60 秒冷却
                VERIFY_SITE_KEYS.forEach { sessionManager.ensureSite(it, userInitiated = true) }
                // 校外时只在校内可达的站点（图书馆、考勤……）改走内置 WebVPN
                CampusProbe.applyAccessMode(sessionManager)
                // 其余站点**尽力而为**（失败只记不抛）：不能因为某个子系统自己挂了就把人挡在门外。
                SESSION_SITE_KEYS.filter { it !in VERIFY_SITE_KEYS }.forEach { key ->
                    runCatching { sessionManager.ensureSite(key, userInitiated = true) }
                        .onFailure {
                            sessionManager.recordDiagnostic("WARN", key, "登录时预热失败（不阻塞登录）：${it.message}") // l10n-ignore
                        }
                }

                if (replaced()) return LoginOutcome.Failed(REPLACED_MESSAGE, retryable = true)
                // 成功才记住（学号密码 + 设备指纹 + 公钥）
                credentials.save(user, password)
                sessionManager.fpVisitorId?.let { credentials.fpVisitorId = it }
                sessionManager.cachedRsaKey?.let { credentials.rsaPublicKey = it }
                // 学校那边改过密码、这里用新密码登上了：账号表里那份也换新，不然切走再切回来又拿旧密码去登。
                // 只在真登成功时换：冷启动恢复的那份没验证过，可能比表里的旧（桌面版在同一张表上改过密码）
                runCatching { accountTable.update(user) { if (it.password == password) it else it.copy(password = password) } }
                loggedIn = true
                LoginOutcome.Success
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (replaced()) return LoginOutcome.Failed(REPLACED_MESSAGE, retryable = true)
                // 没登上去就别占着命名空间：否则所有按账号分目录的存储会开始写一个不存在的账号
                AccountContext.activeAccountId = null
                sessionManager.reconfigureForAnonymous()
                loggedIn = false
                LoginOutcome.Failed(
                    // 认证异常的消息本身就是给用户看的中文（「账号或密码无效」）；其余落到 FriendlyError 的
                    // 网络/兜底分类。两种都不含学号。
                    message = FriendlyError.of(e, ServerStrings.current.actionLogin),
                    retryable = e !is UserFacingFailure,
                )
            }
        } finally {
            loginMutex.unlock()
        }
    }

    /** 退出登录：凭据、cookie、站点快照一起删（与 `DesktopAuth.logout` 逐条同源）。 */
    fun logout() {
        val suffix = AccountContext.suffixFor(AccountContext.activeAccountId)
        // 登录页登进来、由我们自己补进账号表的那条一起移走，密码不留；用户手动加的、桌面版加的不动
        AccountContext.activeAccountId?.takeIf { it in autoListed() }?.let { id ->
            runCatching { accountTable.remove(id) }
            listedStore.putStringSet(KEY_AUTO_LISTED, autoListed() - id)
        }
        sessionManager.clearCredentials()
        sessionManager.forgetAllSites()
        sessionManager.reconfigureForAnonymous()
        AccountContext.activeAccountId = null
        runCatching { SessionBackend.wipe(suffix) }
        credentials.clear()
        loggedIn = false
    }

    /** 账号表：和桌面版共用同一份。 */
    private val accountTable get() = com.xjtu.toolbox.account.AccountStore()
    private val listedStore get() = com.xjtu.toolbox.platform.secureKeyValueStore(AccessToken.STORE_NAME)
    private fun autoListed(): Set<String> = listedStore.getStringSet(KEY_AUTO_LISTED).orEmpty()

    /** 记下 [id] 是我们自己补进账号表的，退出登录时要移走。 */
    internal fun noteAutoListed(id: String) = listedStore.putStringSet(KEY_AUTO_LISTED, autoListed() + id)

    /** [id] 从账号表删掉了：之后用户自己再加回来的，退出登录时不该移走。 */
    internal fun forgetAutoListed(id: String) {
        if (id in autoListed()) listedStore.putStringSet(KEY_AUTO_LISTED, autoListed() - id)
    }

    /** 弹窗出现时取回绑定手机号（顺带设下 `verifyCode` 要用的 `gid`）。 */
    suspend fun prepareMfaDialog(request: MfaRequest) {
        if (mfaReadyFor === request) return
        mfaReadyMutex.withLock {
            if (mfaReadyFor === request) return
            mfaReadyFor = request
            runCatching { withContext(Dispatchers.IO) { request.mfaContext.getPhoneNumber() } }
                .onFailure {
                    sessionManager.recordDiagnostic("WARN", request.siteKey, "取验证手机号失败，弹窗里的验证码可能提不上去：${it.message}") // l10n-ignore
                }
        }
    }

    /**
     * 把一条**已保存**的账号认成「当前身份」：命名空间、凭据、指纹、RSA 公钥一起换（与
     * `:desktop` 的 `DesktopAuth.adoptAccount` 逐条同源）。
     *
     * ⚠️ **不联网**：站点会话是懒的（第一次真取数时自己 ensure）—— 切账号这个动作不该等一次 CAS 往返，
     * 密码错会在下一次取数时报 401/502，而不是在这一刻。
     * ⚠️ **不写** `AccountStore` 的激活指针（`active_account`）：那是桌面端的主键。
     */
    internal fun adoptAccount(account: Account) {
        AccountContext.activeAccountId = account.accountId
        AccountContext.activeAccountType = account.accountType
        sessionManager.reconfigureForAccount(AccountContext.suffixFor(account.accountId))
        sessionManager.setCredentials(account.accountId, account.password)
        sessionManager.accountType = account.accountType.toXjtuLoginAccountType()
        // 带进来的指纹与公钥省下两次往返（且指纹换了会被学校当成新设备、多一发短信）
        sessionManager.fpVisitorId = account.fpVisitorId
        sessionManager.cachedRsaKey = account.freshRsaPublicKey(System.currentTimeMillis())
        // 落盘那一份也要换：否则重启后冷启动恢复到的是上一个账号
        credentials.save(account.accountId, account.password)
        account.fpVisitorId?.let { credentials.fpVisitorId = it }
        account.rsaPublicKey?.let { credentials.rsaPublicKey = it }
        credentials.accountType = sessionManager.accountType
        loggedIn = true
        // 校内外重新判：不判的话校外时图书馆这类只在校内可达的站点仍走直连而失败（#1013），与冷启动恢复同一做法
        sessionManager.unsettleAccessMode()
        networkScope.launch { CampusProbe.applyAccessMode(sessionManager) }
    }

    /**
     * 改密之后把内存会话与落盘的那份凭据一起换成新密码（只给「改的正是当前账号」用）。
     *
     * 不叫 `setCredentials` 就是为了让人一眼看出它同时动了两个地方：不一起换的话，
     * 站点下一次 ensure 还在用旧密码，而重启后冷启动恢复到的也是旧密码。
     */
    internal fun rekeyAccount(accountId: String, newPassword: String) {
        // 用户亲手填的：哪怕和原来一样也解除密码熔断，让统一认证实际验一次
        sessionManager.setCredentials(accountId, newPassword, userConfirmed = true)
        credentials.save(accountId, newPassword)
    }

    private fun restore(saved: Pair<String, String>) {
        val (user, password) = saved
        val accountType = credentials.accountType
        AccountContext.activeAccountId = user
        AccountContext.activeAccountType = accountType.toCoreAccountType()
        sessionManager.reconfigureForAccount(AccountContext.suffixFor(user))
        sessionManager.setCredentials(user, password)
        sessionManager.accountType = accountType
        sessionManager.fpVisitorId = credentials.fpVisitorId
        sessionManager.cachedRsaKey = credentials.rsaPublicKey
        sessionManager.unsettleAccessMode()
        networkScope.launch { CampusProbe.applyAccessMode(sessionManager) }
    }

    companion object {

        /** 站点 key，与 `Sites.kt` / `LoginType.siteKey()` 里的那个字符串一致。 */
        const val LIBRARY_SITE_KEY = "library"
        const val FITNESS_SITE_KEY = "fitness"
        const val JWXT_SITE_KEY = "jwxt"
        const val GSTE_SITE_KEY = "gste"
        const val GMIS_SITE_KEY = "gmis"
        const val CAMPUS_CARD_SITE_KEY = "campus_card"
        const val VENUE_SITE_KEY = "venue"
        const val YWTB_SITE_KEY = "ywtb"
        const val DZPZ_SITE_KEY = "dzpz"
        const val COUPON_SITE_KEY = "coupon"
        /** 考勤。key 是 `AttendanceSession` 那个字面量（`LoginType.ATTENDANCE.siteKey()` 映射到它）。 */
        const val ATTENDANCE_SITE_KEY = "new_attendance"

        /** 思源学堂（`lms`）。`/api/lms*` 进门时用它（与 `:desktop` 的 `DesktopAuth.LMS_SITE_KEY` 同一个值）。 */
        const val LMS_SITE_KEY = LmsSession.SITE_KEY

        /** 教材中心（`jiaocai`）。 */
        const val JIAOCAI_SITE_KEY = JiaocaiSession.SITE_KEY

        /** 移动教务（`jwapp`）。`/api/jwapp/scores` 进门时用它（`jwxt` 那个站点是同一族的第二条上游）。 */
        const val JWAPP_SITE_KEY = JwappSession.SITE_KEY

        /** 人脸识别签到（`iclassface`）。`/api/iclassface/records` 进门时用它。 */
        const val ICLASSFACE_SITE_KEY = IclassfaceSession.SITE_KEY

        /** 学生评教（`qms`）。`/api/jwxt/evaluations*` 进门时用它。 */
        const val QMS_SITE_KEY = QmsSession.SITE_KEY

        private val REPLACED_MESSAGE: String get() = ServerStrings.current.loginAccountSwitched

        /** 登录时用来验证账号的站点，必须成功。 */
        private val VERIFY_SITE_KEYS = listOf(JWXT_SITE_KEY, YWTB_SITE_KEY)

        /** 登录那一步一次建起会话的站点（与 `:desktop` 的 `DesktopAuth.SESSION_SITE_KEYS` 同一份清单）。 */
        private val SESSION_SITE_KEYS = listOf(
            LIBRARY_SITE_KEY,
            FITNESS_SITE_KEY,
            JWXT_SITE_KEY,
            GSTE_SITE_KEY,
            GMIS_SITE_KEY,
            CAMPUS_CARD_SITE_KEY,
            VENUE_SITE_KEY,
            YWTB_SITE_KEY,
            DZPZ_SITE_KEY,
            COUPON_SITE_KEY,
            ATTENDANCE_SITE_KEY,
            LMS_SITE_KEY,
            JWAPP_SITE_KEY,
            ICLASSFACE_SITE_KEY,
            JIAOCAI_SITE_KEY,
            QMS_SITE_KEY,
        )

        /** MFA 一共允许几次验证码（`SessionManager.MFA_MAX_ATTEMPTS` 的对外投影）。 */
        const val MFA_MAX_ATTEMPTS = 3
    }
}

private const val KEY_AUTO_LISTED = "auto_listed_accounts"
