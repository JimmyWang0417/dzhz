// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.lms.KtorLmsIdentity
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.freshRsaPublicKey
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.jiaocai.JiaocaiLogin
import com.xjtu.toolbox.lms.lmsMediaLocation
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.NetworkFailure
import com.xjtu.toolbox.platform.classifyNetworkFailure
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.platform.secureRandomInt
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/** 站点经网关访问时允许到哪些地址，和谁共用同一罐 cookie。 */
internal class GatewayScope(val jar: LoginType, val origins: (WebVpnCodec) -> RestrictedCasOrigins)

/** 业务站点怎么登录、怎么认失效，按业务域分开写。 */
internal interface CampusSiteExtension {
    fun gatewayScope(type: LoginType): GatewayScope? = null
    fun createLogin(
        type: LoginType,
        client: CasClient,
        visitor: String,
        rsaKey: String?,
        identity: XJTULogin.AccountType,
    ): XJTULogin? = null

}

/**
 * 一个账号经 Ktor 直连学校的整份登录会话，切号时由宿主关掉、另建一份。与安卓、桌面的 `AccountSession` 对应：
 * 每个站点的登录状态、密码熔断、失败冷却和网关登录都是同一份规则，见 [SiteLoginState]、[AccountLogins]、[GatewayLogin]。
 *
 * 各站点经网关时 cookie 互相隔离（见 [IsolatedOrigins]），能去哪些地址只在 [CasClient] 逐跳核对，这里不再重复检查。
 */
internal class CampusSession(
    val account: Account,
    internal val mfa: MfaCoordinator,
    internal val client: CasClient,
    private val cookies: AccountCookies = AccountCookies(),
    private val textbookClientFactory: ((Boolean, CookiesStorage) -> CasClient)? = null,
    private val venueClientFactory: ((CookiesStorage) -> CasClient)? = null,
    private val classroomClientFactory: ((Boolean, CookiesStorage) -> CasClient)? = null,
    internal val gatewayCodec: WebVpnCodec? = null,
    private val academicHooks: AcademicSiteHooks? = CampusLifeSiteHooks,
    private val siteExtension: CampusSiteExtension? = CampusLifeDomainsExtension,
    internal val allSitesViaWebVpn: Boolean = false,
    private val networkMode: () -> String = { SettingsStore().networkMode },
) {
    internal val logins = AccountLogins()
    /** 网关票据账号共用，见 [GatewayLogin]。 */
    internal val gatewayGate = LoginGate()
    internal val lifetime: Job get() = logins.lifetime
    private val guard = Any()

    private val identityType = MutableStateFlow(account.accountType)
    internal val visitor = account.fpVisitorId ?: ByteArray(16) { secureRandomInt(256).toByte() }.toHex()
    @Volatile internal var key = account.freshRsaPublicKey(Clock.System.now().toEpochMilliseconds())
    internal val hello = MutableStateFlow<HelloProfile?>(null)
    val cachedHello = hello.asStateFlow()

    private val gatewayTickets = AccountGatewayTickets(cookies.jar("gateway"))
    private val clients = mutableListOf<CasClient>()
    private val routes = mutableMapOf<CasClient, CampusRoute>()
    private val gateways = mutableMapOf<LoginType, CasClient>()
    private val venueClient by lazy { track(checkNotNull(venueClientFactory).invoke(cookies.jar("venue"))) }

    private val sites = mutableMapOf<LoginType, CampusSite>()
    private val textbooks = mutableMapOf<Boolean, CampusSite>()
    private val classrooms = mutableMapOf<Boolean, CampusSite>()

    /** 自动模式下教材系统该不该走网关，在哪种连接模式下判的。 */
    private class TextbookRoute(val mode: String, val viaVpn: Boolean)
    private val textbookRoute = MutableStateFlow<TextbookRoute?>(null)

    private val ready = MutableStateFlow(emptySet<LoginType>())
    internal val readySites = ready.asStateFlow()
    private val webSso = Mutex()
    internal val lmsWebSso = Mutex()
    internal val lmsIdentity = KtorLmsIdentity()
    internal val pluginCasLock = Mutex()
    internal val pluginWebVpnLock = Mutex()
    internal val pluginCasSessions = mutableMapOf<String, PluginCasBinding>()
    internal var pluginWebVpnClient: CasClient? = null
    private var webSsoMark: Pair<YwtbLogin, Long>? = null

    private val verdicts = CampusVerdicts()

    internal val networkChanges: CampusNetworkChanges = CampusNetworkChanges(
        scope = CoroutineScope(lifetime + Dispatchers.IO),
        sessionLock = Mutex(),
        probe = {
            client.hooks.accessGuard?.invoke()
            readCampusNetwork()
        },
        apply = ::applyCampusNetwork,
    )

    /** 只让走错路的站点重新选路。已在途的请求仍使用原客户端，下一次访问才按新路径登录。 */
    private fun applyCampusNetwork(onCampus: Boolean) {
        verdicts.switched(CampusVerdict(
            onCampus, Clock.System.now().toEpochMilliseconds(), networkChanges.revision(),
        ))
        for ((type, site) in synchronizedBlock(guard) { sites.toMap() }) {
            val viaVpn = site.currentRoute?.viaVpn ?: continue
            if (followsChangedRoute(type, allSitesViaWebVpn, viaVpn, onCampus)) site.invalidate()
        }
        textbookRoute.update { known -> known?.let { TextbookRoute(it.mode, !onCampus) } }
        // 教室按有效授权优先选路，旧路径的授权不能压过刚确认的结果。
        synchronizedBlock(guard) { classrooms[onCampus] }?.invalidate()
        publishReadySites()
    }

    fun applyIdentityType(type: AccountType) {
        identityType.value = type
    }

    internal fun usesNetworkMode(mode: String, allSites: Boolean = allSitesViaWebVpn): Boolean =
        networkMode() == mode && allSitesViaWebVpn == allSites

    internal fun browserUsesGateway(type: LoginType): Boolean =
        lifetime.isActive && (type == LoginType.LIBRARY || type == LoginType.VENUE ||
            synchronizedBlock(guard) { sites[type] }?.takeIf { it.hasLogin }?.currentRoute?.viaVpn == true)

    fun isSiteReady(type: LoginType): Boolean = lifetime.isActive && currentSite(type)?.hasLogin == true

    fun recentlyValidated(type: LoginType): Boolean = currentSite(type)?.recentlyValidated == true

    /** 现在这种连接方式下用着的那一个；还没用过就没有。 */
    private fun currentSite(type: LoginType): CampusSite? {
        if (type != LoginType.JIAOCAI) return synchronizedBlock(guard) { sites[type] }
        val vpn = textbookViaVpn() ?: return null
        return synchronizedBlock(guard) { textbooks[vpn] }
    }

    internal fun textbookReady(): Boolean = isSiteReady(LoginType.JIAOCAI)

    /** 登好的凭证；没登过、已失效都是 null，不会去登录。 */
    internal fun loginOf(type: LoginType): XJTULogin? = synchronizedBlock(guard) { sites[type] }?.login

    // ── 后台提醒 ─────────────────────────────────────────
    /** 后台提醒的会话随时可能被叫停，只许读，不弹窗、不发短信。 */
    private val inBackground: Boolean get() = client.hooks.accessGuard != null

    internal fun isSilent(interactive: Boolean): Boolean = !interactive || inBackground

    /** 会改数据的操作先过这里：后台提醒不许写。 */
    internal fun requireForeground() = check(!inBackground) { "后台提醒只读取数据" }

    // ── 存续 ────────────────────────────────────────────
    private fun track(isolated: CasClient): CasClient {
        val open = synchronizedBlock(guard) { lifetime.isActive.also { if (it) clients += isolated } }
        if (!open) isolated.close() // 会话已经关了，没人再来收它
        return isolated
    }

    fun close() {
        logins.close()
        ready.value = emptySet()
        cookies.close()
        for (isolated in synchronizedBlock(guard) { clients.toList() }) isolated.close()
        gatewayTickets.close()
        client.close()
    }

    /** 账号验证通过、存进账号表之后，登录状态才落盘。 */
    fun persistTo(store: KeyValueStore) = cookies.persistTo(store)

    /** 退出登录：存着的登录状态一起清掉。 */
    fun signOut() {
        cookies.clear()
        close()
    }

    internal fun createPluginIsolatedClient(origins: RestrictedCasOrigins): CasClient = track(
        // 插件站点的登录状态只留在内存，卸载、停用后不留痕迹
        if (origins.throughVpn) CasClient.create(cookies = gatewayTickets.siteStorage(), isolatedOrigins = origins)
        else CasClient.create(isolatedOrigins = origins),
    ).withHooks(client.hooks)

    internal fun closePluginClient(isolated: CasClient) {
        synchronizedBlock(guard) { routes.remove(isolated) }
        isolated.close()
    }

    internal suspend fun <T> inSession(block: suspend () -> T): T = logins.whileOpen("") {
        client.hooks.accessGuard?.invoke()
        block()
    }

    // ── 登录 ────────────────────────────────────────────
    suspend fun loginSite(type: LoginType, interactive: Boolean = true): Unit = inSession {
        ensure(type, interactive)
    }

    internal fun loginEpoch(type: LoginType): Long = synchronizedBlock(guard) { sites[type] }?.loginEpoch ?: 0L

    internal suspend fun ensure(type: LoginType, interactive: Boolean): XJTULogin = site(type).ensure(interactive)

    /** 发现 [used] 这份凭证失效了；别的请求刚登好的新凭证不受影响。 */
    internal fun invalidateSite(type: LoginType, used: XJTULogin) {
        synchronizedBlock(guard) { sites[type] }?.invalidate(used)
    }

    /** 用户点了重试：不管看着还有没有效，下次都重新登录。 */
    internal fun invalidateSite(type: LoginType) {
        synchronizedBlock(guard) { sites[type] }?.invalidate()
    }

    private fun site(type: LoginType): CampusSite = synchronizedBlock(guard) {
        sites.getOrPut(type) {
            CampusSite(this, type.name, type.label,
                route = { foreground -> chooseRoute(type, foreground) },
                create = { client -> createLogin(type, client) },
            )
        }
    }

    private fun createLogin(type: LoginType, client: CasClient): XJTULogin = when (type) {
        LoginType.JWXT -> JwxtLogin(client, visitor, key)
        LoginType.YWTB -> YwtbLogin(client, visitor, key)
        LoginType.VENUE -> VenueLogin(client, visitor, key, requireHttpsCredentials = true)
        LoginType.LIBRARY -> LibraryLogin(client, visitor, key, LIBRARY_GATEWAY)
        else -> siteExtension?.createLogin(type, client, visitor, key, identityType.value.toXjtuLoginAccountType())
            ?: error("${type.label}暂未接入")
    }

    internal fun route(client: CasClient): CampusRoute =
        synchronizedBlock(guard) { routes.getOrPut(client) { CampusRoute(this, client) } }

    /** 走网关的路，先把网关登好；连不上时忘掉「该走网关」这个判断，下次重新判校内外。 */
    private suspend fun openGateway(client: CasClient, foreground: Boolean): CampusRoute = route(client).also {
        try {
            it.gateway.ensure(foreground)
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            noteUnreachable(failure, viaVpn = true)
            throw failure
        }
    }

    internal suspend fun ensureGateway(client: CasClient, interactive: Boolean) {
        openGateway(client, foreground = !isSilent(interactive))
    }

    /** 站点自己还登着，只是网关过期了：只续网关。 */
    internal suspend fun reopenGateway(type: LoginType, interactive: Boolean) {
        val route = synchronizedBlock(guard) { sites[type] }?.currentRoute?.takeIf { it.viaVpn } ?: return
        route.gateway.expire()
        openGateway(route.client, foreground = !isSilent(interactive))
    }

    /** 插件声明的站点：登录规则和内置站点一样。 */
    internal fun pluginSite(siteKey: String, label: String, client: CasClient, viaVpn: Boolean, create: (CasClient) -> XJTULogin) =
        CampusSite(this, siteKey, label, { foreground -> if (viaVpn) openGateway(client, foreground) else route(client) }, create)

    private suspend fun chooseRoute(type: LoginType, foreground: Boolean): CampusRoute {
        // 场馆、图书馆只走网关。图书馆没登网关时会停在网关自己的登录壳上，不会转去统一认证
        if (type == LoginType.VENUE) return openGateway(venueClient, foreground)
        if (type == LoginType.LIBRARY) return openGateway(client, foreground)
        if (!followsCampusNetwork(type.followsNetworkByDefault, allSitesViaWebVpn)) return route(client)
        val revision = networkChanges.revision()
        val mode = networkMode()
        val onCampus = if (gatewayCodec == null) CampusNetworkCheck.forcedOnCampus(mode) else onCampus(mode)
        val chosen = if (onCampus != false) route(client) else openGateway(gatewayClient(type), foreground)
        // 判校内外、登网关都可能等一阵，期间换过网就重新选
        return if (networkChanges.revision() == revision) chosen else chooseRoute(type, foreground)
    }

    private fun gatewayClient(type: LoginType): CasClient {
        val scope = when (type) {
            LoginType.JWXT, LoginType.YWTB -> GatewayScope(type) { AcademicOrigins(type, it, academicHooks) }
            else -> siteExtension?.gatewayScope(type) ?: error("${type.label}暂未接入")
        }
        val codec = gatewayCodec ?: throw IOException("WebVPN 未配置")
        return synchronizedBlock(guard) {
            gateways.getOrPut(scope.jar) {
                CasClient.create(
                    cookies = gatewayTickets.siteStorage(cookies.jar("gateway_${scope.jar.name}")),
                    isolatedOrigins = scope.origins(codec),
                ).withHooks(client.hooks).also { clients += it }
            }
        }
    }

    /** 提交一次登录。同一条路上的登录要排队，由调用方先过 [CampusRoute.gate]。 */
    internal suspend fun submit(auth: XJTULogin, siteKey: String, siteLabel: String, silent: Boolean, mfaName: String = siteLabel) {
        val route = currentCoroutineContext()
        withContext(Dispatchers.IO) {
            auth.client.withCasCaller {
                auth.authenticateSite(
                    account.accountId, account.password, siteKey, siteLabel,
                    identityType.value.toXjtuLoginAccountType(), silent, mfa, mfaName,
                ) { route.ensureActive() }
            }
        }
        key = auth.getRsaPublicKey() ?: key
    }

    internal fun publishReadySites() {
        ready.value = if (!lifetime.isActive) emptySet() else buildSet {
            synchronizedBlock(guard) { sites.toMap() }.forEach { (type, site) -> if (site.hasLogin) add(type) }
            if (textbookReady()) add(LoginType.JIAOCAI)
        }
    }

    internal suspend fun officialBrowserCookies(url: String): List<String> = inSession {
        client.officialBrowserCookies(url)
    }

    /** 前台打开校内网页或服务目录前预热一网通办单点登录态。 */
    internal suspend fun prepareBrowserSso(): Unit = inSession {
        ensureWebSso(forBrowser = true)
    }

    internal suspend fun ensureWebSso(forBrowser: Boolean = false): YwtbLogin = webSso.withLock {
        val type = LoginType.YWTB
        var site = ensure(type, interactive = true) as YwtbLogin
        val mark = webSsoMark
        if (mark?.first === site && YwtbLogin.webSsoFresh(mark.second, elapsedRealtimeMs())) {
            return@withLock site
        }
        val probe = probeWebSso(type, site) ?: return@withLock site
        if (forBrowser && probe.code !in 200..299) return@withLock site
        if (!YwtbLogin.webSsoAlive(probe.casUrl)) {
            invalidateSite(type, site)
            site = ensure(type, interactive = true) as YwtbLogin
        }
        webSsoMark = site to elapsedRealtimeMs()
        site
    }

    private suspend fun probeWebSso(type: LoginType, site: YwtbLogin): CasResponse? = try {
        exchangeAtSite(type, site, CasRequest(YwtbLogin.YWTB_LOGIN_URL), followRedirects = true)
    } catch (_: IOException) {
        currentCoroutineContext().ensureActive()
        null
    }

    private suspend fun classroomSite(): CampusSite {
        val mode = networkMode()
        val vpn = CampusNetworkCheck.forcedOnCampus(mode)?.not()
            ?: synchronizedBlock(guard) { classrooms.entries.singleOrNull { it.value.hasLogin }?.key }
            ?: (onCampus(mode) != true)
        return synchronizedBlock(guard) {
            classrooms.getOrPut(vpn) {
                val isolated = track(checkNotNull(classroomClientFactory)(vpn, cookies.jar("classroom_$vpn")))
                CampusSite(this, "js", "智慧教室平台",
                    route = { foreground -> if (vpn) openGateway(isolated, foreground) else route(isolated) },
                    create = { JsLogin(it, visitor, key) },
                    // 令牌寿命服务端直接告诉了我们，留 10 分钟余量，过了就重换
                    probe = { login -> (login as JsLogin).grantOrNull?.isValidNow() == true },
                )
            }
        }
    }

    private fun JsGrant.isValidNow(): Boolean =
        JsLogin.validUntil(obtainedAtMs + timeoutSeconds * 1000L, Clock.System.now().toEpochMilliseconds())

    internal suspend fun classroomRead(request: CasRequest, interactive: Boolean): CasResponse {
        repeat(2) {
            val site = classroomSite()
            val login = site.ensure(interactive) as JsLogin
            val grant = login.grantOrNull ?: throw AuthExpiredException("智慧教室平台")
            val headers = request.headers + mapOf(
                JsLogin.TOKEN_HEADER to grant.token,
                JsLogin.SYSTEM_HEADER to JsLogin.SYSTEM_VALUE,
            )
            val response = try {
                login.client.exchange(CasRequest(request.url, headers, json = request.json), followRedirects = false)
            } catch (failure: IOException) {
                currentCoroutineContext().ensureActive()
                noteUnreachable(failure, login.client.isolatedOrigins?.throughVpn == true)
                if (isReachabilityFailure(failure)) site.invalidate(login)
                throw failure
            }
            val body = response.text
            if (!isClassroomExpired(response.code, body)) return response
            site.invalidate(login)
        }
        throw AuthExpiredException("智慧教室平台")
    }

    private fun isClassroomExpired(code: Int, body: String): Boolean =
        code in 300..399 || CasLoginPages.isAuthStatus(code) || JsLogin.expiredBody(body) || XJTULogin.isAuthFailureResponse(body)

    // ── 教材 ────────────────────────────────────────────
    /** 现在该不该走网关；自动模式还没判过时为 null。 */
    private fun textbookViaVpn(): Boolean? {
        val mode = networkMode()
        return CampusNetworkCheck.forcedOnCampus(mode)?.not() ?: textbookRoute.value?.takeIf { it.mode == mode }?.viaVpn
    }

    private suspend fun resolveTextbookVpn(legacy: Boolean): Boolean {
        val mode = networkMode()
        if (legacy) {
            if (CampusNetworkCheck.forcedOnCampus(mode) == true) throw IOException("旧版教材仅支持经 WebVPN 访问")
            return true
        }
        return textbookViaVpn() ?: ((cachedOnCampus(afterSwitchOnly = true) ?: probeOnCampus())?.not() ?: textbookNeedsVpn())
            .also { textbookRoute.value = TextbookRoute(mode, it) }
    }

    private fun textbookSite(vpn: Boolean): CampusSite = synchronizedBlock(guard) {
        textbooks.getOrPut(vpn) {
            val isolated = textbookClient(vpn)
            CampusSite(this, LoginType.JIAOCAI.name, LoginType.JIAOCAI.label,
                route = { foreground -> if (vpn) openGateway(isolated, foreground) else route(isolated) },
                create = { JiaocaiLogin(it, visitor, key, requireHttpsCredentials = true) },
            )
        }
    }

    private val textbookClients = mutableMapOf<Boolean, CasClient>()

    private fun textbookClient(vpn: Boolean): CasClient = synchronizedBlock(guard) {
        textbookClients.getOrPut(vpn) { track(checkNotNull(textbookClientFactory)(vpn, cookies.jar("textbook_$vpn"))) }
    }

    // 匿名可达性探测，绝不重发认证表单。
    private suspend fun textbookNeedsVpn(): Boolean = try {
        withTimeoutOrNull(4500) {
            textbookClient(false).exchange(CasRequest(JiaocaiLogin.ENTRY), followRedirects = false).code >= 500
        } ?: true
    } catch (failure: IOException) {
        currentCoroutineContext().ensureActive()
        if (isReachabilityFailure(failure)) true else throw failure
    }

    internal suspend fun textbookRequest(
        request: CasRequest,
        followRedirects: Boolean = true,
        sameOriginOnly: Boolean = false,
    ): CasResponse = inSession {
        // 表单只用来检索，重登后可以再发一次
        val legacy = casUrlOrNull(request.url)?.protocol == URLProtocol.HTTP
        repeat(2) {
            val vpn = resolveTextbookVpn(legacy)
            val site = textbookSite(vpn)
            val response = try {
                val login = site.ensure(interactive = true)
                login to login.client.exchange(request, followRedirects = followRedirects, sameOriginOnly = sameOriginOnly)
            } catch (failure: IOException) {
                currentCoroutineContext().ensureActive()
                // 这条路不通：下次重新判该走哪条
                if (!legacy && isReachabilityFailure(failure)) {
                    forgetFailedRoute(vpn)
                    textbookRoute.value = null
                    publishReadySites()
                }
                throw failure
            }
            val (login, answer) = response
            if (!isTextbookExpired(login.client, answer, followRedirects, sameOriginOnly)) return@inSession answer
            site.invalidate(login)
        }
        throw AuthExpiredException(LoginType.JIAOCAI.label)
    }

    private fun isTextbookExpired(
        isolated: CasClient,
        response: CasResponse,
        followRedirects: Boolean,
        sameOriginOnly: Boolean,
    ): Boolean {
        val redirect = if ((!followRedirects || sameOriginOnly) && response.code in 300..399) {
            response.casHeader(HttpHeaders.Location)?.let(response.requestUrl::casResolve)
                ?.let { isolated.isolatedOrigins?.wire(it) }
                ?.let { isolated.isolatedOrigins?.logical(it) }
        } else null
        val body = response.casBytes()
        val html = body.decodeToString(endIndex = minOf(body.size, 64 * 1024))
        return response.code == 401 ||
            needsWebVpnLogin(response.casUrl) ||
            redirect?.let(::needsWebVpnLogin) == true ||
            (html.trimStart().startsWith('<') && CasLoginPages.isAuthFailureResponse(html))
    }

    // ── 业务请求 ─────────────────────────────────────────
    /**
     * 取学堂附件：要边下边写，还要认出跳去签名媒体域的那一跳，不走 [SiteChannel]。登录失效时重登后再取一次。
     * 跳转只跟同源的，去媒体域的交回调用方用不带登录信息的客户端取。
     */
    internal suspend fun lmsFile(request: CasRequest, streamHook: CasStreamHook? = null): CasResponse {
        val type = LoginType.LMS
        repeat(2) {
            val site = ensure(type, interactive = true)
            val response = exchangeAtSite(
                type, site, request, followRedirects = true, sameOriginOnly = true, streamHook = streamHook,
            )
            currentCoroutineContext().ensureActive()
            if (!isLmsFileExpired(site, response)) {
                if (!response.casUrl.host.equals(LmsLogin.HOST, ignoreCase = true)) throw IOException("校园请求跳转到非预期站点")
                if (response.code !in 200..299 && lmsMediaLocation(response) == null) throw CampusHttpError(response.code)
                return response
            }
            invalidateSite(type, site)
        }
        throw AuthExpiredException(type.label)
    }

    private fun isLmsFileExpired(site: XJTULogin, response: CasResponse): Boolean {
        val landed = response.casUrl
        if (response.code == 401 || WebVpnUrl.isLoginLanding(landed) || XJTULogin.isCasLoginUrl(landed)) return true
        if ((site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true) return true
        val next = if (response.code in 300..399) response.casHeader(HttpHeaders.Location)?.let(landed::casResolve) else null
        if (next != null && XJTULogin.isCasLoginUrl(next)) return true
        val bytes = response.casBytes()
        val head = bytes.decodeToString(endIndex = minOf(bytes.size, 8192))
        return head.trimStart().startsWith('<') && CasLoginPages.isAuthFailureResponse(head)
    }

    internal suspend fun exchangeAtSite(
        type: LoginType,
        site: XJTULogin,
        request: CasRequest,
        followRedirects: Boolean,
        bodyMethod: HttpMethod = HttpMethod.Post,
        sameOriginOnly: Boolean = false,
        streamHook: CasStreamHook? = null,
    ): CasResponse = try {
        val transport = if (site.client.isolatedOrigins == null) client else site.client
        transport.exchange(
            request,
            followRedirects = followRedirects,
            bodyMethod = bodyMethod,
            sameOriginOnly = sameOriginOnly,
            streamHook = streamHook,
        )
    } catch (failure: IOException) {
        currentCoroutineContext().ensureActive()
        if (shouldDropSiteOnFailure(type, failure)) {
            forgetFailedRoute(site.client.isolatedOrigins?.throughVpn == true)
            invalidateSite(type, site)
        }
        throw failure
    }

    // VPN 在内部换节点可能没有系统通知。仅作废失败路径的提示，下一次业务访问再探测。
    private fun forgetFailedRoute(viaVpn: Boolean) {
        if (CampusNetworkCheck.forcedOnCampus(networkMode()) == null) verdicts.failed(viaVpn)
    }

    /** 登录时就连不上：忘掉这条路的判断，下次重新选。 */
    internal fun noteUnreachable(failure: IOException, viaVpn: Boolean) {
        if (isReachabilityFailure(failure)) forgetFailedRoute(viaVpn)
    }

    private fun shouldDropSiteOnFailure(type: LoginType, failure: IOException): Boolean =
        followsCampusNetwork(type.followsNetworkByDefault, allSitesViaWebVpn) &&
            failure !is CasOriginRejected &&
            failure !is AccountSwitchedException &&
            CampusNetworkCheck.forcedOnCampus(networkMode()) == null

    private fun isReachabilityFailure(failure: Exception): Boolean =
        failure !is CasOriginRejected && failure !is AccountSwitchedException &&
            classifyNetworkFailure(failure) in setOf(
                NetworkFailure.NO_HOST,
                NetworkFailure.TIMEOUT,
                NetworkFailure.REFUSED,
                NetworkFailure.IO,
            )

    // ── 校内外 ───────────────────────────────────────────
    internal fun cachedOnCampus(afterSwitchOnly: Boolean = false): Boolean? {
        CampusNetworkCheck.forcedOnCampus(networkMode())?.let { return it }
        val last = verdicts.read(afterSwitchOnly) ?: return null
        if (last.revision != networkChanges.revision()) return null
        return last.onCampus.takeIf {
            campusVerdictFresh(last.checkedAt, Clock.System.now().toEpochMilliseconds())
        }
    }

    /** 仅复用已有会话判定是否处于校外，探测过程绝不触发登录或跟随跳转。 */
    internal suspend fun directoryOffCampus(mode: String, online: () -> Boolean?): Boolean? = inSession {
        CampusNetworkCheck.forcedOnCampus(mode)?.let { return@inSession !it }
        if (online() == false) return@inSession null
        probeOnCampus()?.not()
    }

    internal suspend fun isOnCampus(mode: String, online: Boolean?, force: Boolean = false): Boolean? = inSession {
        if (online == false) {
            verdicts.clear()
            return@inSession null
        }
        CampusNetworkCheck.forcedOnCampus(mode)?.let { return@inSession it }
        if (!force) cachedOnCampus()?.let { return@inSession it }
        directoryOffCampus(mode) { online }?.not()
    }

    /** 登录选路用。缓存只认切网后确认过的那一次。 */
    private suspend fun onCampus(mode: String): Boolean? =
        CampusNetworkCheck.forcedOnCampus(mode) ?: cachedOnCampus(afterSwitchOnly = true) ?: probeOnCampus()

    private suspend fun probeOnCampus(): Boolean? {
        val revision = networkChanges.revision()
        val previous = verdicts.read(false)
        val result = readCampusNetwork()
        networkChanges.commit(revision) {
            verdicts.probed(previous, result?.let {
                CampusVerdict(it, Clock.System.now().toEpochMilliseconds(), revision)
            })
        }
        return result.takeIf { networkChanges.revision() == revision }
    }

    private suspend fun readCampusNetwork(): Boolean? = try {
        withTimeoutOrNull(CampusNetworkCheck.TIMEOUT_MS) {
            val token = (loginOf(LoginType.YWTB) as? YwtbLogin)?.idToken
            val headers = if (token.isNullOrBlank()) emptyMap() else mapOf(YwtbToken.HEADER to token)
            val response = client.exchange(CasRequest(CampusNetworkCheck.URL, headers), followRedirects = false)
            if (response.code != 200 || response.casUrl != Url(CampusNetworkCheck.URL)) return@withTimeoutOrNull null
            CampusNetworkCheck.onCampus(response.casText())
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    companion object {
        internal const val WEBVPN_HOST = WebVpnUrl.INSTITUTION
        // HTTP 图书馆服务的 HTTPS 网关入口。
        const val LIBRARY_GATEWAY =
            "https://$WEBVPN_HOST/http-8086/77726476706e69737468656265737421e2f00f902e322648741c9ce29d51367bae38"

        private fun needsWebVpnLogin(url: Url): Boolean =
            WebVpnUrl.isLoginLanding(url) || XJTULogin.casPath(url) != null
    }
}
