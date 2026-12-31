// l10n-ignore-file
package com.xjtu.toolbox.auth

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.xjtu.toolbox.network.cancellingCalls
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.redactBody
import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * 业务站点的会话基类。一个实例对应一个账号在一个业务子系统（jwxt / jwapp / library / …）上的登录，
 * 切号后作废，要从 [SessionManager] 重新取。
 *
 * 1. 登录状态的规则（什么时候探活、什么时候重登、怎么排队）各端共用，见 [SiteLoginState]；
 *    这里只写 OkHttp 怎么登录、怎么探活，本站局部 token 存在 [localToken]。
 * 2. 业务请求经 [executeWithReAuth]：响应表示认证失效时重登，能重发的重发一次，上层不用管。
 *
 * 子类抽象点：
 * - [runLogin]：建立 CAS session + 提取局部 token 的完整过程，并将 token 写入 [localToken]。
 * - [validateLogin]：轻量探活接口验证当前会话有效性。
 * - [decorateRequest]（可选）：为业务请求注入站点特有 header（Authorization / Synjones-Auth 等）。
 */
abstract class SiteSession(
    /** 站点标识（`jwxt` / `library` / ……）。缓存键、诊断、日志都用它。 */
    val siteKey: String,
    /** 站点中文名，用于拼面向用户的错误文案。 */
    override val siteName: String,
    /**
     * 该站点的域名/端口在校外是否物理不可达，必须经 WebVPN 代理才能连通。
     *
     * - `true`（默认）：域名或端口结构本身不对公网开放（如图书馆座位系统走非标准端口
     *   `rg.lib.xjtu.edu.cn:8086`），跟随校内外判定切换直连或网关。
     * - `false`：钉死直连。这不代表"校外一定可用"，只取决于学校当前的网络策略；护网期间
     *   仍可能需要连接校园官方 VPN（操作系统层面，非本 App 的 WebVPN）或回到校园网。
     *   用户打开实验开关「校外全部经 WebVPN」时（[SessionManager.allSitesViaWebVpn]），也跟随判定。
     */
    val mustUseWebVpn: Boolean = true,
) : SiteChannel {
    private lateinit var account: AccountSession
    private lateinit var login: SiteLoginState<SessionBackend>

    /** 登记进账号会话时调一次。 */
    internal fun attach(owner: AccountSession, backend: SessionBackend) {
        account = owner
        login = SiteLoginState(siteKey, siteName, owner.logins, OkHttpLogin())
        login.bind(backend)
    }

    /** 所属的账号会话；凭据、设备指纹在那里。 */
    internal val owner: AccountSession get() = account

    val manager: SessionManager? get() = if (::account.isInitialized) account.manager else null

    /** 现在走的那条路：自己的 cookie、连接池。 */
    val backend: SessionBackend? get() = if (::login.isInitialized) login.route else null

    val client: OkHttpClient
        get() = backend?.client ?: error("SiteSession[$siteKey]: backend not bound")

    val currentAccessMode: AccessMode get() = backend?.accessMode ?: AccessMode.NORMAL

    /** 本站点局部 token / sessionid 仓库。 */
    val localToken: MutableMap<String, String> = ConcurrentHashMap()

    val hasLogin: Boolean get() = ::login.isInitialized && login.hasLogin

    /** 每登成一次加一。外部拿它判断一次调用里有没有真的发生登录（首页刷新据此决定要不要给统一认证留间隔）。 */
    override val loginEpoch: Long get() = login.loginEpoch

    override fun token(name: String): String? = localToken[name]

    /** 会话近期确认有效：现在用它取数不会触发登录。首页下拉 / 返回刷新据此决定能不能提前取（不为刷新去登录）。 */
    val recentlyValidated: Boolean get() = ::login.isInitialized && login.recentlyValidated

    /**
     * 当前这次 [runLogin] 是否为「静默」流程（后台预热 / 保活）。
     * 为 true 时遇到需要用户参与的环节（MFA、图形验证码）必须**直接放弃**：
     * 不弹窗、不下发短信验证码——后台任务无权打扰用户，更不该替用户消耗短信配额。
     * 同一站点的登录是排队的，不会被另一次登录改掉。
     */
    @Volatile protected var silentLogin: Boolean = false
        private set

    /**
     * 下一轮 [executeWithReAuth] 触发的重认证是否走静默（#631，插件后台请求用）。
     * true 时需要 MFA/图形验证码直接抛错，不弹窗。请求发起方在调用前设置——同一会话的
     * 插件请求经互斥串行（PluginRuntime 侧），不会出现两个并发请求各要一种模式的竞态。
     */
    @Volatile var reAuthSilent: Boolean = false

    /**
     * 在 [backend] 上完成一次完整登录流程：走 CAS 状态机 + 提取本站点局部 token 并存入 [localToken]。
     * 子类一般会实例化 [XJTULogin]，遇 MFA 状态等待 UI 输入。
     */
    @Throws(IOException::class)
    protected abstract suspend fun runLogin(username: String, password: String, backend: SessionBackend)

    /**
     * 用轻量接口探测当前会话有效性。
     * 抛 IOException 表示网络错（保留现状）；返回 false 表示明确失效；
     * null 表示本站没有探活手段，照常信任但不算确认过（不给快照续期）。
     */
    @Throws(IOException::class)
    protected open suspend fun validateLogin(): Boolean? = null

    /**
     * 业务层的「疑似过期」确认探针（如 legacy 接口靠失败文案猜登录失效时用）：
     * true=会话其实有效（按普通业务失败处理，别触发整页退出重登），false=确认失效，null=本站无探活手段。
     */
    suspend fun probeSessionValid(): Boolean? = validateLogin()

    /** 为业务请求注入本站 header，各站点带什么见 [SiteRules.headers]。 */
    open fun decorateRequest(builder: Request.Builder): Request.Builder = builder.apply {
        SiteRules.headers(siteKey, ::token).forEach { (name, value) -> header(name, value) }
    }

    /** 判断响应是否表示认证失效（401、403 / CAS 登录页 / Safety Verify）。子类可根据业务返回格式重写。 */
    open fun isAuthFailureResponse(response: Response, bodyPreview: String?): Boolean {
        if (SiteRules.authStatus(siteKey, response.code)) return true
        if (XJTULogin.isCasLoginUrl(response.request.url) || WebVpnUtil.isLoginLanding(response.request.url)) return true
        // 不跟随跳转的请求（提交、取图）看 Location
        if (response.redirectsToLogin()) return true
        if (bodyPreview != null && XJTULogin.isAuthFailureResponse(bodyPreview)) return true
        // 有的站点看地址就知道，不等正文
        return SiteRules.expired(
            siteKey, WebVpnUtil.originalPath(response.request.url), response.header("Content-Type").orEmpty(), bodyPreview.orEmpty(),
        )
    }

    /**
     * 确保本站点处于可用认证态：刚确认过的直接用，否则探活，失效了才走 [runLogin]。参数见 [SiteLoginState.ensure]。
     */
    @Throws(IOException::class)
    override suspend fun ensureLogin(
        force: Boolean,
        staleEpoch: Long,
        userInitiated: Boolean,
        silent: Boolean,
    ) = login.ensure(force, staleEpoch, userInitiated, silent)

    /** 本站点会话已失效：清内存状态、删掉当前这条路上的快照，不动共享 cookies。 */
    fun invalidateLogin() = login.invalidate()

    internal fun bind(target: SessionBackend) = login.bind(target)

    internal fun close() = login.close()

    /** 执行 [block]，途中切了账号就取消并抛 [AccountSwitchedException]。不经 [executeWithReAuth] 自己发请求的调用方用它。 */
    suspend fun <T> whileOpen(block: suspend () -> T): T = login.whileOpen(block)

    private inner class OkHttpLogin : SiteLoginPort<SessionBackend> {
        override suspend fun prepare(foreground: Boolean, userInitiated: Boolean): SessionBackend {
            if (account.credentials == null) throw AuthExpiredException(siteName, "未配置凭据")
            // 校内外还没判定完时，跟随判定的站点先等：按旧模式去连校内地址，校外会白等到连接超时
            if (account.manager.followsAccessMode(this@SiteSession)) account.manager.awaitAccessMode()
            val target = checkNotNull(login.route)
            if (target.accessMode == AccessMode.WEBVPN) account.gateway.ensure(foreground, userInitiated)
            return target
        }

        override suspend fun restore(route: SessionBackend): (() -> Unit)? =
            withContext(Dispatchers.IO) { runCatching { route.snapshots.load(siteKey) }.getOrNull() }
                ?.let { tokens -> { localToken.putAll(tokens) } }

        override suspend fun probe(route: SessionBackend): Boolean? =
            withContext(Dispatchers.IO) { cancellingCalls { validateLogin() } }

        override suspend fun login(route: SessionBackend, silent: Boolean): () -> Unit {
            val (username, password) = checkNotNull(account.credentials)
            silentLogin = silent
            try {
                withContext(Dispatchers.IO) { cancellingCalls { runLogin(username, password, route) } }
            } finally {
                silentLogin = false
            }
            return {} // 各站点的 runLogin 自己写 localToken
        }

        override fun save(route: SessionBackend) = route.snapshots.save(siteKey, HashMap(localToken))

        override fun clear() = localToken.clear()

        override fun removeSaved(route: SessionBackend) = route.snapshots.remove(siteKey)
    }

    /**
     * 业务请求统一入口。响应表示认证失效时重登，再按 [replayOnAuthFailure] 决定是否重发一次；重发仍失败抛 [AuthExpiredException]。
     * 调用方传入的 request 无需预注 header—— [decorateRequest] 负责补齐。
     *
     * @param followRedirects 为 false 时 3xx 原样回给调用方。只有「URL 来自不可信输入、但请求由这台机器发出」的
     * 那类取数用它（教材封面，见 #597）：默认跟随的话，一个合法主机的 302 就能把请求带到任意地方。
     * @param replayOnAuthFailure 重登后要不要把同一个请求再发一次。默认只有 GET 会；用 POST 做查询的接口由调用方
     * 说明可以重发，会改数据的提交不重发，直接抛 [AuthExpiredException] 交回页面。
     */
    @Throws(IOException::class, AuthExpiredException::class)
    suspend fun executeWithReAuth(
        request: Request,
        followRedirects: Boolean = true,
        replayOnAuthFailure: Boolean = request.method == "GET" || request.method == "HEAD",
    ): Response = login.whileOpen {
        val epoch = login.loginEpoch
        attempt(request, followRedirects, replayOnAuthFailure)?.let { return@whileOpen it }
        if (!replayOnAuthFailure) throw AuthExpiredException(siteName, "$siteName 登录态已失效")
        account.manager.recordDiagnostic("WARN", siteKey, "业务请求认证失效，准备重认证并重放请求")
        reAuthenticate(epoch)
        attempt(request, followRedirects, replayOnAuthFailure)
            ?: throw AuthExpiredException(siteName, "$siteName 登录态已失效")
    }

    override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply {
        val built = request.toOkHttpRequest(oneShot = call == SiteCall.REPEATABLE || call == SiteCall.SUBMIT)
        val wire = if (method == null) built else built.newBuilder().method(method, built.body).build()
        val response = if (call == SiteCall.RAW) sendRaw(wire, followRedirects)
        else executeWithReAuth(wire, followRedirects, replayOnAuthFailure = call != SiteCall.SUBMIT)
        return withContext(Dispatchers.IO) {
            response.use {
                val charset = it.body.contentType()?.charset() ?: Charsets.UTF_8
                SiteReply(
                    it.code, it.request.url.toString(), it.body.bytes(),
                    it.header("Content-Type").orEmpty(), it.header("Location"),
                ) { bytes -> String(bytes, charset) }
            }
        }
    }

    /** 网关会话死了就先续上，查询再发一次；站点自己的登录状态不管。 */
    private suspend fun sendRaw(request: Request, followRedirects: Boolean): Response = whileOpen {
        val first = sendPlain(request, followRedirects)
        if (request.method != "GET" || !isGatewayLanding(first.request.url, first.headers["Location"])) return@whileOpen first
        first.close()
        account.gateway.expire()
        account.gateway.ensure(foreground = !mustStaySilent(), userInitiated = false)
        sendPlain(request, followRedirects)
    }

    private suspend fun sendPlain(request: Request, followRedirects: Boolean): Response = withContext(Dispatchers.IO) {
        cancellingCalls {
            val route = client
            val caller = if (followRedirects) route
            else route.newBuilder().followRedirects(false).followSslRedirects(false).build()
            caller.newCall(request).execute()
        }
    }

    override suspend fun image(url: String, referer: String?): ByteArray? = try {
        whileOpen {
            val target = url.toHttpUrlOrNull() ?: return@whileOpen null
            val request = Request.Builder().url(target).apply { referer?.let { header("Referer", it) } }.build()
            withContext(Dispatchers.IO) {
                client.newCall(request).execute().use { reply ->
                    // 被带去登录页时回的是网页
                    val page = reply.header("Content-Type").orEmpty().contains("html", ignoreCase = true)
                    if (reply.isSuccessful && !page) reply.body.bytes() else null
                }
            }
        }
    } catch (_: IOException) {
        null
    }

    /** 不先把会话标成失效：并发的请求可能刚登好一份新的，由 [epoch] 决定是复用还是真正重登。 */
    private suspend fun reAuthenticate(epoch: Long) = ensureLogin(
        force = true, staleEpoch = epoch, silent = mustStaySilent(),
    )

    private suspend fun mustStaySilent() = reAuthSilent || currentCoroutineContext()[SilentReAuth] != null

    /** 发一次。响应表示认证失效时留下判据、关掉响应并返回 null。 */
    private suspend fun attempt(request: Request, followRedirects: Boolean, replayable: Boolean): Response? {
        checkSessionGuard()
        val route = checkNotNull(login.route) { "SiteSession[$siteKey]: backend not bound" }
        val call = withContext(Dispatchers.IO) {
            val client = if (followRedirects) route.client else route.client.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .apply { if (!replayable) retryOnConnectionFailure(false) }
                .build()
            client.newCall(decorateRequest(request.newBuilder()).build())
        }
        // 切号、站点注销时阻塞在读上的请求也要立刻断开
        val registration = login.lifetime.invokeOnCompletion { call.cancel() }
        var response: Response? = null
        try {
            withContext(Dispatchers.IO) { response = call.execute() }
            checkSessionGuard()
            return inspect(checkNotNull(response), replayable)
        } catch (e: Throwable) {
            response?.close()
            throw e
        } finally {
            registration.dispose()
        }
    }

    /** 能用的响应原样或读完后交回；认证失效的关掉，返回 null。 */
    private suspend fun inspect(response: Response, replayable: Boolean): Response? {
        // 只对文本类响应做预览。二进制流（PDF/图片/附件下载）不可能是 CAS 登录页，
        // 却要为此多拷贝+解码 8KB —— 下载路径上白白多一次缓冲。
        val preview = if (isTextualResponse(response)) {
            withContext(Dispatchers.IO) {
                try { response.peekBody(8192).string() } catch (_: Exception) { null }
            }
        } else null
        if (!isAuthFailureResponse(response, preview)) {
            // 上面只在 IO 上预读了前 8KB；调用方多在主线程协程里接着读 body，超过 8KB 的那段就成了主线程
            // 网络读，被 StrictMode 拦下（全校课程查询一页就超）。文本响应在这里整份读进内存再交出去
            return if (bufferable(response)) withContext(Dispatchers.IO) { buffered(response) } else response
        }
        if (replayable) traceAuthFailure(response, preview)
        // 被网关打回登录前页：网关会话死了，重登前得先让网关续上
        if (isGatewayLanding(response.request.url, response.headers["Location"])) account.gateway.expire()
        withContext(Dispatchers.IO) { response.close() }
        return null
    }

    /**
     * 判成"认证失效"时必须留下判据：到底是 401/403，还是响应体被识别成了 CAS 登录页。
     * 只打一句 "auth failure" 的话，遇到误判（业务接口返回 403 但会话其实是好的）根本无从分辨——
     * 教务学期列表接口就是这么被卡住的。
     */
    private fun traceAuthFailure(response: Response, preview: String?) {
        val failedUrl = WebVpnUtil.getOriginalUrl(response.request.url.toString()) ?: response.request.url.toString()
        val title = preview?.let { Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
        // 路径是判据（哪个接口），敏感的只在参数里，去掉参数即可
        val failure = "[$siteKey] auth failure: code=${response.code} path=${failedUrl.substringBefore('?')} " +
            "title=${title.redactBody(80)} preview=${preview.redactBody(160)}"
        Log.w(TAG, failure)
        AuthTrace.write("WARN", AuthTrace.redact(failure, 400))
        // 403 这类错误页的正文是判据（「无权访问」还是 WAF 拦截），去掉标签后记一段；响应头只记名字
        val pageText = preview?.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")?.replace(Regex("<[^>]+>"), " ")
        AuthTrace.write(
            "WARN",
            "[$siteKey] 失效页正文：${AuthTrace.redact(pageText, 400)} | 响应头：${response.headers.names().joinToString(",")}",
        )
    }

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

    /** Content-Type 是否属于「可能是登录页/JSON 错误」的文本类型。缺省无 CT 时按文本处理（保守）。 */
    private fun isTextualResponse(response: Response): Boolean {
        val ct = response.header("Content-Type")?.lowercase() ?: return true
        // docx/pptx/xlsx（vnd.openxmlformats-officedocument.*）、odt 等类型名里也带 xml、text，但它们是二进制附件
        if ("officedocument" in ct || "opendocument" in ct) return false
        return "json" in ct || "html" in ct || "text" in ct || "xml" in ct || "javascript" in ct
    }

    companion object {
        private const val TAG = "SiteSession"

        /** 整份缓冲的上限：比这大的文本（声明了长度的）照旧流式交出。 */
        private const val MAX_BUFFERED_BODY = 8L * 1024 * 1024
    }
}

/**
 * 判「响应是不是网关打回登录前页」：响应 URL 本身是网关登录页，或 Location 头指向网关登录页。
 * 不跟随重定向的调用里，网关登录页在 Location 上；相对地址（如 "/login"）先按请求 URL 解析成绝对地址，
 * 否则匹配不上网关主机。
 */
internal fun isGatewayLanding(requestUrl: okhttp3.HttpUrl, locationHeader: String?): Boolean =
    WebVpnUtil.isLoginLanding(requestUrl) ||
        locationHeader?.let { requestUrl.resolve(it) }?.let { WebVpnUtil.isLoginLanding(it) } == true
