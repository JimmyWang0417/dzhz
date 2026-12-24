package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.freshRsaPublicKey
import com.xjtu.toolbox.emptyroom.LiveRoomQuery
import com.xjtu.toolbox.emptyroom.parseLiveSnapshot
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.platform.secureRandomInt
import com.xjtu.toolbox.schedule.JsScheduleCore
import com.xjtu.toolbox.schedule.JwxtScheduleCore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlin.time.Clock
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** 供后续 PR 扩展额外业务站点（如 LMS、成绩单、校园卡、场馆、图书馆等）的会话钩子。 */
internal interface CampusSiteExtension {
    suspend fun createLogin(
        type: LoginType,
        transport: suspend (origins: (WebVpnCodec) -> RestrictedCasOrigins, jar: LoginType) -> CasClient,
        visitor: String,
        rsaKey: String?,
        identity: XJTULogin.AccountType,
    ): XJTULogin? = null

    fun isSiteLoginEntry(site: XJTULogin, url: Url): Boolean = false
    fun isSiteAuthFailure(type: LoginType, site: XJTULogin, code: Int, text: String): Boolean = false
}

/** 单个已提交账号的 Ktor 会话容器，统一管理 WebVPN 票据、CAS/MFA 登录、课表与实时教室查询。 */
internal class CampusSession(
    val account: Account,
    private val mfa: MfaCoordinator,
    private val client: CasClient,
    private val classroomClientFactory: ((Boolean) -> CasClient)? = null,
    private val gatewayCodec: WebVpnCodec? = null,
    private val gatewayFactory: ((RestrictedCasOrigins) -> CasClient)? = null,
    private val academicHooks: AcademicSiteHooks? = null,
    private val siteExtension: CampusSiteExtension? = null,
    private val allSitesViaWebVpn: Boolean = false,
    private val validationClock: TimeSource = TimeSource.Monotonic,
    private val networkMode: () -> String = { SettingsStore().networkMode },
) {
    private val lock = Mutex()
    private val identityType = MutableStateFlow(account.accountType)
    private val sites = mutableMapOf<LoginType, XJTULogin>()
    private val validatedAt = mutableMapOf<XJTULogin, TimeMark>()
    private val visitor = account.fpVisitorId ?: ByteArray(16) { secureRandomInt(256).toByte() }.toHex()
    private var key = account.freshRsaPublicKey(Clock.System.now().toEpochMilliseconds())
    private val lifetime = Job()
    private val gatewayTickets = AccountGatewayTickets().also { tickets ->
        lifetime.invokeOnCompletion { tickets.close() }
    }
    private val gateways = mutableMapOf<LoginType, Lazy<CasClient>>()
    private val gatewaySites = MutableStateFlow(emptySet<LoginType>())
    private val ready = MutableStateFlow(emptySet<LoginType>())
    internal val readySites = ready.asStateFlow()

    private class SiteBinding<T>(val client: CasClient) {
        var login: T? = null
    }

    private val classroomSessions = mutableMapOf<Boolean, SiteBinding<JsGrant>>()
    private val webSso = Mutex()
    private var webSsoMark: Pair<YwtbLogin, Long>? = null

    private data class CampusVerdict(val onCampus: Boolean, val checkedAt: Long)
    private val lastVerdict = MutableStateFlow<CampusVerdict?>(null)

    fun applyIdentityType(type: AccountType) {
        identityType.value = type
    }

    internal fun usesNetworkMode(mode: String, allSites: Boolean = allSitesViaWebVpn): Boolean =
        networkMode() == mode && allSitesViaWebVpn == allSites

    internal fun browserUsesGateway(type: LoginType): Boolean =
        lifetime.isActive && (type == LoginType.LIBRARY || type == LoginType.VENUE || type in gatewaySites.value)

    fun isSiteReady(type: LoginType): Boolean = checkSite(type) { true }

    fun recentlyValidated(type: LoginType): Boolean = checkSite(type) { login ->
        validatedAt[login]?.let { isRecentSiteValidation(it.elapsedNow().inWholeMilliseconds) } == true
    }

    private inline fun checkSite(type: LoginType, matches: (XJTULogin) -> Boolean): Boolean {
        if (!lock.tryLock()) return false
        return try {
            val login = sites[type] ?: return false
            lifetime.isActive && matches(login)
        } finally {
            lock.unlock()
        }
    }

    fun close() {
        lifetime.cancel()
        ready.value = emptySet()
        client.close()
    }

    internal suspend fun <T> inSession(block: suspend () -> T): T = coroutineScope {
        // 保留调用方协程父子关系，同时在会话关闭时联动取消当前操作。
        val operation = coroutineContext.job
        val registration = lifetime.invokeOnCompletion { operation.cancel() }
        try {
            operation.ensureActive()
            client.hooks.accessGuard?.invoke()
            block()
        } finally {
            registration.dispose()
        }
    }

    suspend fun loginSite(type: LoginType, interactive: Boolean = true): Unit = inSession {
        ensure(type, interactive)
    }

    /** 校验教务（及可选一网通办）凭据有效性，返回更新后的设备指纹与公钥。 */
    suspend fun verifyCredentials(includeYwtb: Boolean): Pair<String, String?> = inSession {
        ensure(LoginType.JWXT, interactive = true, fresh = true)
        if (includeYwtb) ensure(LoginType.YWTB, interactive = true)
        visitor to key
    }

    internal suspend fun officialBrowserCookies(url: String): List<String> = inSession {
        client.officialBrowserCookies(url).also {
            currentCoroutineContext().ensureActive()
            lifetime.ensureActive()
        }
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

    /** 保持原始请求头与表单顺序（含空表单 POST）向教务系统发送请求。 */
    suspend fun requestJwxt(request: CasRequest, interactive: Boolean): String = inSession {
        val prefix = JwxtSite.BASE + "/"
        require(request.url.startsWith(prefix) && request.json == null)
        validateJwxtHeaders(request.headers, prefix)
        requestSite(LoginType.JWXT, request, interactive).casText()
    }

    private fun validateJwxtHeaders(headers: Map<String, String>, prefix: String) {
        for ((name, value) in headers) {
            require(name == "Accept" || name == "X-Requested-With" || (name == "Referer" && value.startsWith(prefix)))
            require(value.none { it.isISOControl() })
        }
    }

    /** 返回绑定当前会话的教务课表核心实现，供上层课表仓直接调用。 */
    internal fun jwxtScheduleCore(interactive: Boolean): JwxtScheduleCore = JwxtScheduleCore { url, form, headers ->
        requestJwxt(CasRequest(url, headers, form = form), interactive)
    }

    internal suspend fun classroomSchedule(term: String, interactive: Boolean) = inSession {
        val (binding, grant) = classroomSession(interactive)
        JsScheduleCore { request -> classroomRead(binding, grant, request) }.getSchedule(term)
    }

    internal suspend fun liveRooms(campus: String, interactive: Boolean) = inSession {
        require(client.hooks.accessGuard == null)
        val request = LiveRoomQuery.request(campus)
        val (binding, grant) = classroomSession(interactive)
        val (code, body) = classroomRead(binding, grant, request)
        if (code !in 200..299) throw IOException("实时状态请求失败：HTTP $code")
        parseLiveSnapshot(campus, body, Clock.System.now().toEpochMilliseconds())
    }

    /** 仅复用已有会话判定是否处于校外，探测过程绝不触发登录或跟随跳转。 */
    internal suspend fun directoryOffCampus(mode: String, online: () -> Boolean?): Boolean? = inSession {
        lifetime.ensureActive()
        CampusNetworkCheck.forcedOnCampus(mode)?.let { return@inSession !it }
        if (online() == false) return@inSession null
        probeOnCampus { lock.withLock { (sites[LoginType.YWTB] as? YwtbLogin)?.idToken } }?.not()
    }

    internal suspend fun isOnCampus(mode: String, online: Boolean?, force: Boolean = false): Boolean? = inSession {
        if (online == false) {
            lastVerdict.value = null
            return@inSession null
        }
        CampusNetworkCheck.forcedOnCampus(mode)?.let { return@inSession it }
        val last = lastVerdict.value
        if (!force && last != null && campusVerdictFresh(last.checkedAt, Clock.System.now().toEpochMilliseconds())) {
            return@inSession last.onCampus
        }
        directoryOffCampus(mode) { online }?.not()
    }

    internal suspend fun ensure(type: LoginType, interactive: Boolean, fresh: Boolean = false): XJTULogin =
        withContext(Dispatchers.IO) {
            lock.withLock {
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                sites[type]?.let { if (!fresh) return@withLock it }
                val auth = buildSiteLogin(type, interactive, fresh)
                authenticate(auth, type.name, type.label, interactive)
                sites[type] = auth
                validatedAt[auth] = validationClock.markNow()
                publishReadySites()
                if (auth.client.isolatedOrigins?.throughVpn == true) gatewaySites.value += type
                else gatewaySites.value -= type
                auth
            }
        }

    private suspend fun buildSiteLogin(type: LoginType, interactive: Boolean, fresh: Boolean): XJTULogin {
        val transport: suspend ((WebVpnCodec) -> RestrictedCasOrigins, LoginType) -> CasClient =
            { origins, jar -> selectTransport(type, origins, jar, interactive) }
        val identity = identityType.value.toXjtuLoginAccountType()
        return when (type) {
            LoginType.JWXT -> JwxtLogin(
                transport({ AcademicOrigins(type, it, academicHooks) }, type),
                visitor,
                key,
                allowExistingSession = !fresh,
            )
            LoginType.YWTB -> YwtbLogin(
                transport({ AcademicOrigins(type, it, academicHooks) }, type),
                visitor,
                key,
            )
            else -> siteExtension?.createLogin(type, transport, visitor, key, identity)
                ?: error("${type.label}暂未接入")
        }
    }

    private suspend fun selectTransport(
        type: LoginType,
        origins: (WebVpnCodec) -> RestrictedCasOrigins,
        jar: LoginType,
        interactive: Boolean,
    ): CasClient {
        if (!followsCampusNetwork(type.followsNetworkByDefault, allSitesViaWebVpn)) return client
        val mode = networkMode()
        val onCampus = if (gatewayCodec == null) CampusNetworkCheck.forcedOnCampus(mode) else onCampusLocked(mode)
        if (onCampus != false) return client
        val scoped = gateways.getOrPut(jar) { createGateway(origins) }.value
        ensureGateway(scoped, interactive)
        return scoped
    }

    private fun createGateway(origins: (WebVpnCodec) -> RestrictedCasOrigins): Lazy<CasClient> = lazy {
        val policy = origins(gatewayCodec ?: throw IOException("WebVPN 未配置"))
        val scoped = gatewayFactory?.invoke(policy)
            ?: CasClient.create(cookies = gatewayTickets.siteStorage(), isolatedOrigins = policy)
        scoped.withHooks(client.hooks).also { isolated ->
            lifetime.invokeOnCompletion { isolated.close() }
            check(isolated.isolatedOrigins === policy)
        }
    }

    private suspend fun ensureGateway(isolated: CasClient, interactive: Boolean) {
        val landing = isolated.exchange(CasRequest(WebVpnUrl.LOGIN_URL))
        if (!needsWebVpnLogin(landing.casUrl)) return
        val gateway = object : XJTULogin(
            WebVpnUrl.LOGIN_URL,
            isolated,
            visitor,
            key,
            requireHttpsCredentials = true,
        ) {
            override fun postLogin(response: CasResponse) {
                if (needsWebVpnLogin(response.casUrl)) throw AuthExpiredException("WebVPN")
            }
        }
        authenticate(gateway, "webvpn", "WebVPN", interactive)
    }

    private suspend fun authenticate(auth: XJTULogin, siteKey: String, siteLabel: String, interactive: Boolean) {
        auth.client.withCasCaller {
            auth.authenticateSite(
                account.accountId,
                account.password,
                siteKey,
                siteLabel,
                identityType.value.toXjtuLoginAccountType(),
                !interactive || client.hooks.accessGuard != null,
                mfa,
            ) {
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
            }
        }
        currentCoroutineContext().ensureActive()
        key = auth.getRsaPublicKey() ?: key
    }

    private suspend fun classroomSession(interactive: Boolean): Pair<SiteBinding<JsGrant>, JsGrant> =
        withContext(Dispatchers.IO) {
            lock.withLock {
                lifetime.ensureActive()
                val vpn = resolveClassroomVpn()
                val binding = classroomSessions.getOrPut(vpn) {
                    val isolated = checkNotNull(classroomClientFactory)(vpn)
                    lifetime.invokeOnCompletion { isolated.close() }
                    check(isolated.isolatedOrigins?.throughVpn == vpn)
                    SiteBinding(isolated)
                }
                check(binding.client.isolatedOrigins is ClassroomOrigins)
                val now = Clock.System.now().toEpochMilliseconds()
                val grant = binding.login?.takeIf { it.isValidAt(now) } ?: run {
                    if (vpn) ensureGateway(binding.client, interactive)
                    val login = JsLogin(binding.client, visitor, key)
                    authenticate(login, "js", "智慧教室平台", interactive)
                    checkNotNull(login.grantOrNull).also { binding.login = it }
                }
                binding to grant
            }
        }

    private suspend fun resolveClassroomVpn(): Boolean {
        val mode = networkMode()
        val now = Clock.System.now().toEpochMilliseconds()
        CampusNetworkCheck.forcedOnCampus(mode)?.let { return !it }
        val active = classroomSessions.entries.singleOrNull { it.value.login?.isValidAt(now) == true }
        return active?.key ?: (onCampusLocked(mode) != true)
    }

    private fun JsGrant.isValidAt(nowMs: Long): Boolean =
        JsLogin.validUntil(obtainedAtMs + timeoutSeconds * 1000L, nowMs)

    private suspend fun classroomRead(
        binding: SiteBinding<JsGrant>,
        grant: JsGrant,
        request: CasRequest,
    ): Pair<Int, String> {
        val allowed = request.form == null &&
            if (request.json == null) request.url in LiveRoomQuery.urls else request.url == JsLogin.SCHEDULE_URL
        require(allowed)
        val headers = request.headers + mapOf(
            JsLogin.TOKEN_HEADER to grant.token,
            JsLogin.SYSTEM_HEADER to JsLogin.SYSTEM_VALUE,
        )
        val response = try {
            binding.client.exchange(CasRequest(request.url, headers, json = request.json), followRedirects = false)
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            if (failure !is CasOriginRejected && failure !is AccountSwitchedException) invalidateClassroom(binding, grant)
            throw failure
        }
        val body = response.text
        if (isClassroomExpired(response.code, body)) {
            invalidateClassroom(binding, grant)
            throw AuthExpiredException("智慧教室平台")
        }
        return response.code to body
    }

    private suspend fun invalidateClassroom(binding: SiteBinding<JsGrant>, grant: JsGrant) = lock.withLock {
        if (binding.login === grant) binding.login = null
    }

    private fun isClassroomExpired(code: Int, body: String): Boolean =
        code in 300..399 || code == 401 || code == 403 ||
            JsLogin.expiredBody(body) || XJTULogin.isAuthFailureResponse(body)

    internal suspend fun requestSite(
        type: LoginType,
        original: CasRequest,
        interactive: Boolean,
        retried: Boolean = false,
        sameOriginOnly: Boolean = false,
        streamHook: CasStreamHook? = null,
    ): CasResponse {
        val target = Url(original.url)
        val site = ensure(type, interactive)
        val isGet = original.form == null && original.json == null
        lifetime.ensureActive()
        val response = exchangeAtSite(
            type,
            site,
            original,
            followRedirects = isGet || (!sameOriginOnly && site.client.isolatedOrigins == null),
            sameOriginOnly = sameOriginOnly,
            streamHook = streamHook,
        )
        currentCoroutineContext().ensureActive()
        lifetime.ensureActive()
        val sameHost = response.casUrl.host.equals(target.host, ignoreCase = true)
        if (isSiteExpired(type, site, response, sameOriginOnly, sameHost)) {
            invalidateSite(type, site)
            if (isGet && !retried) {
                return requestSite(type, original, interactive, retried = true, sameOriginOnly = sameOriginOnly, streamHook = streamHook)
            }
            throw AuthExpiredException(type.label)
        }
        if (!sameHost) throw IOException("校园请求跳转到非预期站点")
        if (response.code !in 200..299) throw CampusHttpError(response.code)
        return response
    }

    private fun isSiteExpired(
        type: LoginType,
        site: XJTULogin,
        response: CasResponse,
        sameOriginOnly: Boolean,
        sameHost: Boolean,
    ): Boolean {
        val text = peekBody(response, sameOriginOnly)
        if (isRedirectToLogin(site, response, sameOriginOnly)) return true
        if (text.trimStart().startsWith('<') && CasLoginPages.isAuthFailureResponse(text)) return true
        if (!sameHost) return false
        return response.code == 401 || siteExtension?.isSiteAuthFailure(type, site, response.code, text) == true
    }

    private fun peekBody(response: CasResponse, sameOriginOnly: Boolean): String {
        if (!sameOriginOnly) return response.casText()
        val bytes = response.casBytes()
        return bytes.decodeToString(endIndex = minOf(bytes.size, 8192))
    }

    private fun isRedirectToLogin(site: XJTULogin, response: CasResponse, sameOriginOnly: Boolean): Boolean {
        if (WebVpnUrl.isLoginLanding(response.casUrl) || XJTULogin.isCasLoginUrl(response.casUrl)) return true
        if ((site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true) return true
        if (siteExtension?.isSiteLoginEntry(site, response.casUrl) == true) return true
        if (!sameOriginOnly || response.code !in 300..399) return false
        val target = response.casHeader(HttpHeaders.Location)?.let { loc ->
            runCatching { URLBuilder(response.casUrl).takeFrom(loc).build() }.getOrNull()
        } ?: return false
        return XJTULogin.isCasLoginUrl(target) || siteExtension?.isSiteLoginEntry(site, target) == true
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
        if (shouldDropSiteOnFailure(type, failure)) invalidateSite(type, site)
        throw failure
    }

    private fun shouldDropSiteOnFailure(type: LoginType, failure: IOException): Boolean =
        followsCampusNetwork(type.followsNetworkByDefault, allSitesViaWebVpn) &&
            failure !is CasOriginRejected &&
            failure !is AccountSwitchedException &&
            CampusNetworkCheck.forcedOnCampus(networkMode()) == null

    private suspend fun onCampusLocked(mode: String): Boolean? =
        CampusNetworkCheck.forcedOnCampus(mode) ?: probeOnCampus {
            (sites[LoginType.YWTB] as? YwtbLogin)?.idToken
        }

    private suspend fun probeOnCampus(currentToken: suspend () -> String?): Boolean? {
        val result = try {
            withTimeoutOrNull(CampusNetworkCheck.TIMEOUT_MS) {
                val token = currentToken()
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
        lifetime.ensureActive()
        lastVerdict.value = result?.let { CampusVerdict(it, Clock.System.now().toEpochMilliseconds()) }
        return result
    }

    internal suspend fun invalidateSite(type: LoginType, site: XJTULogin) = lock.withLock {
        if (sites[type] === site) removeSite(type)
    }

    private fun removeSite(type: LoginType) {
        sites.remove(type)?.let { validatedAt.remove(it) }
        gatewaySites.value -= type
        publishReadySites()
    }

    private fun publishReadySites() {
        ready.value = sites.keys.toSet()
    }

    companion object {
        private fun needsWebVpnLogin(url: Url): Boolean =
            WebVpnUrl.isLoginLanding(url) || XJTULogin.casPath(url) != null
    }
}
