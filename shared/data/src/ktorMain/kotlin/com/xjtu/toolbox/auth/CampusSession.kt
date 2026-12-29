// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.BrowserCookieInstall
import com.xjtu.toolbox.account.freshRsaPublicKey
import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.AttendanceRead
import com.xjtu.toolbox.browser.BrowserDestination
import com.xjtu.toolbox.browser.SCHOOL_COOKIE_HOSTS
import com.xjtu.toolbox.card.CampusCardContract
import com.xjtu.toolbox.coupon.CouponFilter
import com.xjtu.toolbox.coupon.CouponProtocol
import com.xjtu.toolbox.emptyroom.LiveRoomQuery
import com.xjtu.toolbox.emptyroom.parseLiveSnapshot
import com.xjtu.toolbox.fitness.FitnessWire
import com.xjtu.toolbox.fitness.sportsAuthFailure
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.iclassface.IclassfaceLogin
import com.xjtu.toolbox.jiaocai.JiaocaiLogin
import com.xjtu.toolbox.jiaocai1.Jiaocai1ApiCore
import com.xjtu.toolbox.judge.QmsProtocol
import com.xjtu.toolbox.jwapp.JwappEndpoints
import com.xjtu.toolbox.library.LibraryBookingQuery
import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.lms.LmsIndexProfile
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.lms.lmsMediaLocation
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.platform.NetworkFailure
import com.xjtu.toolbox.platform.classifyNetworkFailure
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.platform.secureRandomInt
import com.xjtu.toolbox.schedule.JsScheduleCore
import com.xjtu.toolbox.schedule.JwxtScheduleCore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import com.xjtu.toolbox.ywtb.YwtbProfile
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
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
    fun prepareRequest(site: XJTULogin, original: CasRequest, sameOriginOnly: Boolean): CasRequest = original
}

/** 单个已提交账号的 Ktor 会话容器，统一管理 WebVPN 票据、CAS/MFA 登录、课表、实时教室与学术域访问。 */
internal class CampusSession(
    val account: Account,
    internal val mfa: MfaCoordinator,
    internal val client: CasClient,
    private val textbookClientFactory: ((Boolean) -> CasClient)? = null,
    private val venueClientFactory: (() -> CasClient)? = null,
    private val libraryClientFactory: (() -> CasClient)? = null,
    private val classroomClientFactory: ((Boolean) -> CasClient)? = null,
    internal val gatewayCodec: WebVpnCodec? = null,
    private val gatewayFactory: ((RestrictedCasOrigins) -> CasClient)? = null,
    private val academicHooks: AcademicSiteHooks? = CampusLifeSiteHooks,
    private val siteExtension: CampusSiteExtension? = CampusLifeDomainsExtension,
    internal val allSitesViaWebVpn: Boolean = false,
    internal val validationClock: TimeSource = TimeSource.Monotonic,
    private val networkMode: () -> String = { SettingsStore().networkMode },
) {
    internal val lock = Mutex()
    private val identityType = MutableStateFlow(account.accountType)
    internal val sites = mutableMapOf<LoginType, XJTULogin>()
    internal val validatedAt = mutableMapOf<XJTULogin, TimeMark>()
    internal val visitor = account.fpVisitorId ?: ByteArray(16) { secureRandomInt(256).toByte() }.toHex()
    internal var key = account.freshRsaPublicKey(Clock.System.now().toEpochMilliseconds())
    internal var webVpnExpired = false
    internal val hello = MutableStateFlow<HelloProfile?>(null)
    val cachedHello = hello.asStateFlow()
    private val venueClientLazy = lazy {
        checkNotNull(venueClientFactory).invoke().also { isolated ->
            check(isolated.isolatedOrigins is VenueOrigins)
            lifetime.invokeOnCompletion { isolated.close() }
        }
    }
    internal val venueClient get() = venueClientLazy.value
    private val libraryClientLazy = lazy {
        val scoped = libraryClientFactory?.invoke()
            ?: CasClient.create(
                cookies = gatewayTickets.siteStorage(),
                isolatedOrigins = LibraryOrigins(checkNotNull(gatewayCodec)),
            )
        scoped.withHooks(client.hooks).also { isolated ->
            lifetime.invokeOnCompletion { isolated.close() }
            check(isolated.isolatedOrigins is LibraryOrigins)
        }
    }
    internal val libraryClient get() = libraryClientLazy.value
    internal val usesLibraryGateway: Boolean get() = libraryClientFactory != null || gatewayCodec != null
    internal val lifetime = Job()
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

    private val textbookSessions = mutableMapOf<Boolean, SiteBinding<JiaocaiLogin>>()
    private var automaticTextbookVpn: Boolean? = null
    private var activeTextbookMode: String? = null
    private val classroomSessions = mutableMapOf<Boolean, SiteBinding<JsGrant>>()
    private val webSso = Mutex()
    internal val lmsWebSso = Mutex()
    internal val pluginCasLock = Mutex()
    internal val pluginWebVpnLock = Mutex()
    internal val pluginCasSessions = mutableMapOf<String, PluginCasBinding>()
    internal var pluginWebVpnClient: CasClient? = null
    private var webSsoMark: Pair<YwtbLogin, Long>? = null

    private val verdicts = CampusVerdicts()

    internal val networkChanges: CampusNetworkChanges = CampusNetworkChanges(
        scope = CoroutineScope(lifetime + Dispatchers.IO),
        sessionLock = lock,
        probe = {
            client.hooks.accessGuard?.invoke()
            readCampusNetwork { lock.withLock { (sites[LoginType.YWTB] as? YwtbLogin)?.idToken } }
        },
        apply = ::applyCampusNetwork,
    )

    /** 只解除走错路径的绑定。已在途的请求仍使用原客户端，下一次访问才按新路径登录。 */
    private fun applyCampusNetwork(onCampus: Boolean) {
        verdicts.switched(CampusVerdict(
            onCampus, Clock.System.now().toEpochMilliseconds(), networkChanges.revision(),
        ))
        for (type in sites.keys.toList()) {
            if (gatewayCodec != null && followsChangedRoute(type, allSitesViaWebVpn, type in gatewaySites.value, onCampus)) {
                removeSite(type)
            }
        }
        if (activeTextbookMode != null && automaticTextbookVpn == onCampus) {
            automaticTextbookVpn = !onCampus
            publishReadySites()
        }
        // 教室按有效授权优先选路，旧路径的授权不能压过刚确认的结果。
        classroomSessions[onCampus]?.login = null
    }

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

    internal fun accessGuardActive(): Boolean = client.hooks.accessGuard != null

    private inline fun checkSite(type: LoginType, matches: (XJTULogin) -> Boolean): Boolean {
        if (!lock.tryLock()) return false
        return try {
            val login = if (type == LoginType.JIAOCAI) currentTextbookLogin() else sites[type]
            lifetime.isActive && login != null && matches(login)
        } finally {
            lock.unlock()
        }
    }

    internal fun textbookReady(): Boolean = currentTextbookLogin() != null

    private fun currentTextbookLogin(): JiaocaiLogin? {
        val mode = networkMode()
        val vpn = CampusNetworkCheck.forcedOnCampus(mode)?.not() ?: automaticTextbookVpn
        return if (mode == activeTextbookMode && vpn != null) textbookSessions[vpn]?.login else null
    }

    private fun textbookSession(vpn: Boolean): SiteBinding<JiaocaiLogin> =
        textbookSessions.getOrPut(vpn) {
            val isolated = checkNotNull(textbookClientFactory)(vpn)
            lifetime.invokeOnCompletion { isolated.close() }
            check(isolated.isolatedOrigins?.throughVpn == vpn)
            SiteBinding(isolated)
        }

    fun close() {
        lifetime.cancel()
        ready.value = emptySet()
        hello.value = null
        // lifetime.cancel() already triggers close() on every isolated client; tryLock avoids blocking close().
        if (pluginCasLock.tryLock()) {
            try {
                pluginCasSessions.values.forEach { it.client.close() }
                pluginCasSessions.clear()
                pluginWebVpnClient?.close()
                pluginWebVpnClient = null
            } finally {
                pluginCasLock.unlock()
            }
        }
        client.close()
    }

    internal fun createPluginIsolatedClient(origins: RestrictedCasOrigins): CasClient {
        val scoped = gatewayFactory?.invoke(origins)
            ?: if (origins.throughVpn) {
                CasClient.create(cookies = gatewayTickets.siteStorage(), isolatedOrigins = origins)
            } else {
                CasClient.create(isolatedOrigins = origins)
            }
        return scoped.withHooks(client.hooks).also { isolated ->
            lifetime.invokeOnCompletion { isolated.close() }
            check(isolated.isolatedOrigins === origins)
        }
    }

    internal fun cachedOnCampusForPlugin(): Boolean? = cachedOnCampus()

    private fun cachedOnCampus(afterSwitchOnly: Boolean = false): Boolean? {
        CampusNetworkCheck.forcedOnCampus(networkMode())?.let { return it }
        val last = verdicts.read(afterSwitchOnly) ?: return null
        if (last.revision != networkChanges.revision()) return null
        return last.onCampus.takeIf {
            campusVerdictFresh(last.checkedAt, Clock.System.now().toEpochMilliseconds())
        }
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

    private var webVpnValidatedAt: TimeMark? = null

    /**
     * 预热常用站点并在校外/WebVPN 模式下静默保活网关票据。
     * 严格非交互：不会弹出 MFA、不会替用户首次登录，非取消异常静默吞掉。
     */
    internal suspend fun warmUp(types: List<LoginType>) = inSession {
        if (accessGuardActive()) return@inSession
        for (type in types.distinct()) {
            warmExistingSite(type, renewOnMiss = true)
        }
        keepAliveWebVpn()
    }

    /**
     * 探活已绑定的业务会话（覆盖全部 15 个 [LoginType]）。
     *
     * 默认 `renewOnMiss = false` 保持纯探活语义：不进 ensure、网关登录或 MFA，也不跟随失效重定向。
     * 传入 `renewOnMiss = true` 时，仅在已有登录票据（TGC / WebVPN 票据）、非后台提醒会话且未被
     * [CasGate] 拦截的前提下，对明确失效的站点执行严格非交互的静默续登（`interactive = false`）。
     */
    internal suspend fun warmExistingSite(type: LoginType, renewOnMiss: Boolean = false) = inSession {
        if (type !in WARMABLE_SITES) return@inSession
        if (renewOnMiss && accessGuardActive()) return@inSession
        withContext(Dispatchers.IO) {
            var shouldRenew = false
            if (!lock.tryLock()) return@withContext
            try {
                val login = if (type == LoginType.JIAOCAI) currentTextbookLogin() else sites[type]
                if (login == null) {
                    if (!renewOnMiss || !canRenewSilentlyLocked(type) || !hasExistingTicketForLocked(type)) {
                        return@withContext
                    }
                    shouldRenew = true
                } else {
                    val last = validatedAt[login] ?: return@withContext
                    if (isRecentSiteValidation(last.elapsedNow().inWholeMilliseconds)) return@withContext
                    val transport = login.client
                    val issuer = issuerFor(type, transport)
                    if (!transport.hasLoginTicket(issuer)) return@withContext
                    val outcome = probeSite(type, login, transport)
                    currentCoroutineContext().ensureActive()
                    when (outcome) {
                        ProbeResult.VALID -> if (lifetime.isActive) validatedAt[login] = validationClock.markNow()
                        ProbeResult.INVALID -> if (renewOnMiss && lifetime.isActive && canRenewSilentlyLocked(type)) {
                            clearBindingLocked(type, login)
                            shouldRenew = true
                        }
                        ProbeResult.ERROR -> Unit
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // 探活失败保留旧状态，由下次主动访问走已有的过期处理。
            } finally {
                lock.unlock()
            }
            if (shouldRenew) {
                silentRenew(type)
            }
        }
    }

    /** 校外或 WebVPN 模式下，仅在已有活跃网关票据时静默探活并必要时免交互续期网关会话。 */
    internal suspend fun keepAliveWebVpn() = inSession {
        if (accessGuardActive()) return@inSession
        if (CasGate.blockedReason(account.accountId to account.password) != null) return@inSession
        withContext(Dispatchers.IO) {
            if (!lock.tryLock()) return@withContext
            try {
                if (!lifetime.isActive) return@withContext
                val mode = networkMode()
                val onCampus = if (gatewayCodec == null) CampusNetworkCheck.forcedOnCampus(mode) else onCampusLocked(mode)
                if (onCampus != false) return@withContext
                if (webVpnValidatedAt?.let { isRecentSiteValidation(it.elapsedNow().inWholeMilliseconds) } == true) {
                    return@withContext
                }
                val candidate = activeWebVpnClientLocked() ?: return@withContext
                val landing = candidate.exchange(CasRequest(WEBVPN_LOGIN_URL), followRedirects = false)
                currentCoroutineContext().ensureActive()
                if (landing.code >= 500) return@withContext
                val needsLogin = when {
                    landing.code in 300..399 -> {
                        val dest = landing.casHeader(HttpHeaders.Location)?.let(landing.casUrl::casResolve)
                            ?: return@withContext
                        if (dest.host.equals(WEBVPN_HOST, ignoreCase = true) &&
                            !WebVpnUrl.isLoginPath(dest.encodedPath) && !needsWebVpnLogin(dest)
                        ) {
                            webVpnExpired = false
                            webVpnValidatedAt = validationClock.markNow()
                            return@withContext
                        }
                        needsWebVpnLogin(dest)
                    }
                    landing.code in 200..299 -> {
                        if (!needsWebVpnLogin(landing.casUrl) &&
                            !WebVpnUrl.isLoginPath(landing.casUrl.encodedPath) &&
                            !XJTULogin.isAuthFailureResponse(landing.casText())
                        ) {
                            webVpnExpired = false
                            webVpnValidatedAt = validationClock.markNow()
                            return@withContext
                        }
                        true
                    }
                    landing.code == 401 || landing.code == 403 -> true
                    else -> false
                }
                if (!needsLogin) return@withContext
                webVpnExpired = true
                webVpnValidatedAt = null
                if (CasGate.blockedReason(account.accountId to account.password) != null) return@withContext
                val gateway = object : XJTULogin(
                    WEBVPN_LOGIN_URL, candidate, visitor, key,
                    requireHttpsCredentials = true,
                ) {
                    override fun postLogin(response: CasResponse) {
                        if (needsWebVpnLogin(response.casUrl)) throw AuthExpiredException("WebVPN")
                    }
                }
                authenticate(gateway, "webvpn", "WebVPN", interactive = false)
                currentCoroutineContext().ensureActive()
                if (lifetime.isActive) {
                    webVpnExpired = false
                    webVpnValidatedAt = validationClock.markNow()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // 静默保活失败不打断用户，交回下次主动访问网关站点处理。
            } finally {
                lock.unlock()
            }
        }
    }

    private fun issuerFor(type: LoginType, transport: CasClient): String =
        if (type == LoginType.LIBRARY || transport.isolatedOrigins?.throughVpn == true) WEBVPN_LOGIN_URL
        else XJTULogin.LOGIN_URL

    private fun canRenewSilentlyLocked(type: LoginType): Boolean =
        !accessGuardActive() &&
            lifetime.isActive &&
            (type != LoginType.JIAOCAI || textbookClientFactory != null) &&
            (type != LoginType.VENUE || venueClientFactory != null) &&
            CasGate.blockedReason(account.accountId to account.password) == null

    private suspend fun hasExistingTicketForLocked(type: LoginType): Boolean {
        if (type == LoginType.JIAOCAI) {
            return textbookSessions.values.any { it.client.hasLoginTicket(issuerFor(type, it.client)) }
        }
        if (type == LoginType.VENUE) {
            return venueClientLazy.isInitialized() && venueClientLazy.value.hasLoginTicket(WEBVPN_LOGIN_URL)
        }
        if (type == LoginType.LIBRARY) {
            return if (usesLibraryGateway) {
                libraryClientLazy.isInitialized() && libraryClientLazy.value.hasLoginTicket(WEBVPN_LOGIN_URL)
            } else client.hasLoginTicket(WEBVPN_LOGIN_URL)
        }
        val followsNetwork = followsCampusNetwork(type.followsNetworkByDefault, allSitesViaWebVpn)
        val forcedOffCampus = followsNetwork && CampusNetworkCheck.forcedOnCampus(networkMode()) == false
        if (!forcedOffCampus && client.hasLoginTicket(XJTULogin.LOGIN_URL)) return true
        if (!followsNetwork) return false
        val jar = if (type == LoginType.ICLASSFACE) LoginType.ATTENDANCE else type
        return gateways[jar]?.takeIf { it.isInitialized() }?.value?.hasLoginTicket(WEBVPN_LOGIN_URL) == true ||
            gateways.values.any { it.isInitialized() && it.value.hasLoginTicket(WEBVPN_LOGIN_URL) }
    }

    private suspend fun activeWebVpnClientLocked(): CasClient? {
        gateways.values.firstOrNull { it.isInitialized() && it.value.hasLoginTicket(WEBVPN_LOGIN_URL) }
            ?.value?.let { return it }
        if (venueClientLazy.isInitialized() && venueClientLazy.value.hasLoginTicket(WEBVPN_LOGIN_URL)) {
            return venueClientLazy.value
        }
        if (libraryClientLazy.isInitialized() && libraryClientLazy.value.hasLoginTicket(WEBVPN_LOGIN_URL)) {
            return libraryClientLazy.value
        }
        textbookSessions[true]?.client?.takeIf { it.hasLoginTicket(WEBVPN_LOGIN_URL) }?.let { return it }
        return client.takeIf { it.hasLoginTicket(WEBVPN_LOGIN_URL) }
    }

    private fun clearBindingLocked(type: LoginType, expected: XJTULogin) {
        if (type == LoginType.JIAOCAI) {
            validatedAt.remove(expected)
            textbookSessions.values.firstOrNull { it.login === expected }?.login = null
            publishReadySites()
        } else if (sites[type] === expected) {
            removeSite(type)
            if (type == LoginType.LIBRARY) {
                webVpnExpired = true
                webVpnValidatedAt = null
            }
        }
    }

    private suspend fun silentRenew(type: LoginType) {
        if (accessGuardActive() || !lifetime.isActive) return
        if (CasGate.blockedReason(account.accountId to account.password) != null) return
        try {
            if (type == LoginType.JIAOCAI) ensureTextbook(interactive = false, legacy = false)
            else ensure(type, interactive = false)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // 静默续登失败（含 MFA、图形验证码或凭据失效）留给下次前台交互登录处理。
        }
    }

    private suspend fun probeSite(type: LoginType, login: XJTULogin, transport: CasClient): ProbeResult = when (login) {
        is SsLogin -> if (transport.withCasCaller { SsLogin.validate(transport) }) ProbeResult.VALID else ProbeResult.INVALID
        is DzpzLogin -> {
            val response = transport.exchange(DzpzLogin.userInfoRequest(), followRedirects = false)
            when {
                response.code >= 500 -> ProbeResult.ERROR
                response.code == 200 && login.userId != null && DzpzLogin.parseUserId(response.casText()) == login.userId -> ProbeResult.VALID
                else -> ProbeResult.INVALID
            }
        }
        is JwappLogin -> {
            val token = login.authToken?.takeIf { it.isNotBlank() }
            if (token == null) ProbeResult.INVALID else {
                val response = transport.exchange(
                    CasRequest(JwappEndpoints.SCHOOL_TIME, mapOf(JwappLogin.TOKEN_HEADER to token)),
                    followRedirects = false,
                )
                val text = response.casText()
                val root = parseJsonObjectOrNull(text)
                when {
                    response.code >= 500 -> ProbeResult.ERROR
                    response.code == 200 && casAtSite(response.casUrl.toString(), Url(JwappEndpoints.SCHOOL_TIME).host) &&
                        !response.isHtml() && !JwappLogin.isAuthFailureBody(text) && !XJTULogin.isAuthFailureResponse(text) &&
                        (root?.get("code") as? JsonPrimitive)?.contentOrNull == "200" -> ProbeResult.VALID
                    else -> ProbeResult.INVALID
                }
            }
        }
        is AttendanceLogin -> {
            val token = login.authToken?.takeIf { it.isNotBlank() }
            val base = login.resolvedBaseUrl?.takeIf { it.isNotBlank() }
            if (token == null || base == null) ProbeResult.INVALID else {
                val url = base + AttendanceRead.PROFILE.path
                val response = transport.exchange(
                    CasRequest(
                        url,
                        mapOf(
                            AttendanceLogin.TOKEN_HEADER to token,
                            AttendanceLogin.SYSTEM_HEADER to AttendanceLogin.SYSTEM_VALUE,
                            HttpHeaders.Accept to "application/json",
                        ),
                    ),
                    followRedirects = false,
                )
                val text = response.casText()
                val root = parseJsonObjectOrNull(text)
                when {
                    response.code >= 500 -> ProbeResult.ERROR
                    response.code == 200 && casAtSite(response.casUrl.toString(), Url(url).host) &&
                        !response.isHtml() && !AttendanceLogin.isExpired(text) && !XJTULogin.isAuthFailureResponse(text) &&
                        (root?.get("code") as? JsonPrimitive)?.contentOrNull == "0" -> ProbeResult.VALID
                    else -> ProbeResult.INVALID
                }
            }
        }
        is YwtbLogin -> {
            val token = login.idToken?.takeIf { it.isNotBlank() }
            if (token == null) ProbeResult.INVALID else {
                val response = transport.exchange(
                    CasRequest(YwtbProfile.URL, YwtbProfile.headers + (YwtbToken.HEADER to token)),
                    followRedirects = false,
                )
                val text = response.casText()
                when {
                    response.code >= 500 -> ProbeResult.ERROR
                    response.code == 200 && response.casUrl == Url(YwtbProfile.URL) &&
                        !response.isHtml() && !YwtbToken.expired(text) && !XJTULogin.isAuthFailureResponse(text) &&
                        runCatching { YwtbProfile.parse(response.code, text) }.isSuccess -> ProbeResult.VALID
                    else -> ProbeResult.INVALID
                }
            }
        }
        is CampusCardLogin -> {
            if (login.accessToken.isNullOrBlank() || login.cardAccount.isNullOrBlank()) ProbeResult.INVALID else {
                val response = transport.exchange(
                    login.makeAuthRequest(CampusCardLogin.USER_URL).request,
                    followRedirects = false,
                )
                val text = response.casText()
                val root = parseJsonObjectOrNull(text)
                val data = root?.get("data") as? JsonObject
                when {
                    response.code >= 500 -> ProbeResult.ERROR
                    response.code == 200 && casAtSite(response.casUrl.toString(), CampusCardLogin.HOST) &&
                        !response.isHtml() && !CampusCardContract.isAuthFailureBody(text) &&
                        root != null && CampusCardContract.businessCode(root) == "200" &&
                        (data?.get("cardAccount") as? JsonPrimitive)?.contentOrNull == login.cardAccount -> ProbeResult.VALID
                    else -> ProbeResult.INVALID
                }
            }
        }
        is LandingCasLogin -> if (type != LoginType.QMS) ProbeResult.INVALID else {
            val response = transport.exchange(
                CasRequest(
                    QmsProtocol.TASKS_API,
                    mapOf(HttpHeaders.Accept to "application/json", HttpHeaders.Referrer to QmsProtocol.LOGIN_URL),
                ),
                followRedirects = false,
            )
            val text = response.casText()
            when {
                response.code >= 500 -> ProbeResult.ERROR
                response.code == 200 && casAtSite(response.casUrl.toString(), QmsProtocol.HOST) &&
                    !response.isHtml() && parseJsonObjectOrNull(text) != null &&
                    !XJTULogin.isAuthFailureResponse(text) -> ProbeResult.VALID
                else -> ProbeResult.INVALID
            }
        }
        is JwxtLogin -> {
            val response = transport.exchange(
                CasRequest(
                    JwxtEndpoint.CURRENT_USER.url,
                    mapOf(HttpHeaders.Accept to "application/json", CasRequest.AJAX_HEADER),
                ),
                followRedirects = false,
            )
            val text = response.casText()
            val root = parseJsonObjectOrNull(text)
            val code = (root?.get("code") as? JsonPrimitive)?.contentOrNull
            when {
                response.code >= 500 -> ProbeResult.ERROR
                response.code == 200 && JwxtLogin.atSite(response.casUrl) &&
                    !response.isHtml() && !XJTULogin.isAuthFailureResponse(text) &&
                    root != null && (code == null || code == "0" || code == "200") &&
                    (root["datas"] is JsonObject || code == "0" || code == "200") -> ProbeResult.VALID
                else -> ProbeResult.INVALID
            }
        }
        is LibraryLogin -> {
            val viaOrigins = transport.isolatedOrigins != null
            val probeUrl = if (viaOrigins) "${LibraryPages.BASE_URL}/seat/" else "$LIBRARY_GATEWAY/seat/"
            val gatewayPrefix = Url(LIBRARY_GATEWAY).encodedPath.trimEnd('/') + "/"
            val response = transport.exchange(
                CasRequest(probeUrl, mapOf(HttpHeaders.Referrer to probeUrl)),
                followRedirects = false,
            )
            val text = response.casText()
            val atLibrary = if (viaOrigins) {
                response.casUrl.host.equals(Url(LibraryPages.BASE_URL).host, ignoreCase = true)
            } else {
                response.casUrl.host.equals(WEBVPN_HOST, ignoreCase = true) &&
                    response.casUrl.encodedPath.startsWith(gatewayPrefix)
            }
            when {
                response.code >= 500 -> ProbeResult.ERROR
                response.code == 200 &&
                    atLibrary &&
                    !WebVpnUrl.isLoginLanding(response.casUrl) &&
                    !XJTULogin.isCasLoginUrl(response.casUrl) &&
                    !LibraryBookingQuery.isRedirectedToLogin(text, response.casUrl.toString()) &&
                    (text.contains("btn-group") || text.contains("tab-select") ||
                        text.contains("qseat") || text.contains("scount") || text.contains("座位")) -> ProbeResult.VALID
                else -> ProbeResult.INVALID
            }
        }
        is LmsLogin -> {
            val url = "${LmsLogin.BASE_URL}/${LmsIndexProfile.PROFILE}"
            val response = transport.exchange(
                CasRequest(url, LmsLogin.API_HEADERS),
                followRedirects = false,
            )
            val text = response.casText()
            val root = parseJsonObjectOrNull(text)
            when {
                response.code >= 500 -> ProbeResult.ERROR
                response.code == 200 && casAtSite(response.casUrl.toString(), LmsLogin.HOST) &&
                    !response.isHtml() && !needsWebVpnLogin(response.casUrl) &&
                    !XJTULogin.isAuthFailureResponse(text) &&
                    (root?.get("id") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.let { it > 0 } == true -> ProbeResult.VALID
                else -> ProbeResult.INVALID
            }
        }
        is KtorFitnessLogin -> {
            val request = FitnessWire.checkLoginRequest(login.tokens())
            if (request == null) ProbeResult.INVALID else {
                val response = transport.exchange(request, followRedirects = false)
                val text = response.casText()
                when {
                    response.code >= 500 -> ProbeResult.ERROR
                    response.code == 200 && casAtSite(response.casUrl.toString(), FitnessWire.TARGET_HOST) &&
                        !response.isHtml() && !needsWebVpnLogin(response.casUrl) &&
                        !FitnessWire.isLegacySessionLost(text) && !sportsAuthFailure(text) &&
                        !XJTULogin.isAuthFailureResponse(text) &&
                        FitnessWire.checkLoginResponse(response.code, text) -> ProbeResult.VALID
                    else -> ProbeResult.INVALID
                }
            }
        }
        is VenueLogin -> {
            val response = transport.exchange(
                CasRequest(VenueEndpoint.products(1), mapOf(HttpHeaders.Referrer to VenueBrowserLinks.HOME)),
                followRedirects = false,
            )
            val text = response.casText()
            val origins = transport.isolatedOrigins as? VenueOrigins
            val expired = origins?.expired(response) == true ||
                VenueLogin.expired(response.casUrl.encodedPath, text) ||
                XJTULogin.isAuthFailureResponse(text)
            when {
                response.code >= 500 -> ProbeResult.ERROR
                !expired && response.code == 200 && !response.isHtml() &&
                    text.trimStart().let { it.startsWith("[") && it != "[]" } -> ProbeResult.VALID
                else -> ProbeResult.INVALID
            }
        }
        is CouponLogin -> {
            val token = login.authToken?.takeIf { it.isNotBlank() }
            if (token == null) ProbeResult.INVALID else {
                val filter = CouponFilter.AVAILABLE
                val body = """{"pageNum":1,"pageSize":1,"obj":{"typeId":4,"status":"${filter.status}","count":"${filter.count}","expired":"${filter.expired}"},"json":true}"""
                val response = transport.exchange(
                    CasRequest(
                        CouponProtocol.LIST_URL,
                        CouponProtocol.headers + (HttpHeaders.Authorization to token),
                        json = body,
                    ),
                    followRedirects = false,
                )
                val text = response.casText()
                val root = parseJsonObjectOrNull(text)
                when {
                    response.code >= 500 -> ProbeResult.ERROR
                    response.code == 200 && casAtSite(response.casUrl.toString(), Url(CouponProtocol.BASE_URL).host) &&
                        !response.isHtml() && !needsWebVpnLogin(response.casUrl) &&
                        !CouponProtocol.isLoginHtml(text) && !CouponLogin.isAuthFailureBody(text) &&
                        !XJTULogin.isAuthFailureResponse(text) &&
                        (root?.get("code") as? JsonPrimitive)?.contentOrNull == "200" -> ProbeResult.VALID
                    else -> ProbeResult.INVALID
                }
            }
        }
        is IclassfaceLogin -> {
            val targetUrl = IclassfaceLogin.FACE_DETECT_URL
            val response = transport.exchange(CasRequest(targetUrl), followRedirects = false)
            val text = response.casText()
            when {
                response.code >= 500 -> ProbeResult.ERROR
                response.code == 200 &&
                    casAtSite(response.casUrl.toString(), Url(IclassfaceLogin.BASE_URL).host) &&
                    response.casUrl.encodedPath == Url(targetUrl).encodedPath &&
                    !WebVpnUrl.isLoginLanding(response.casUrl) &&
                    !XJTULogin.isCasLoginUrl(response.casUrl) &&
                    !XJTULogin.isAuthFailureResponse(text) &&
                    text.isNotBlank() -> ProbeResult.VALID
                else -> ProbeResult.INVALID
            }
        }
        is JiaocaiLogin -> {
            val url = "${JiaocaiLogin.BASE}/engine2/search/search-list" +
                "?wfwfid=17071&keyWord=&pageIndex=1&pageSize=1&pageId=13858&searchStrategy=0&searchId=10700"
            val response = transport.exchange(
                CasRequest(url, mapOf(HttpHeaders.Referrer to "${JiaocaiLogin.BASE}/", CasRequest.AJAX_HEADER)),
                followRedirects = false,
            )
            val text = response.casText()
            val root = parseJsonObjectOrNull(text)
            when {
                response.code >= 500 -> ProbeResult.ERROR
                response.code == 200 && casAtSite(response.casUrl.toString(), JiaocaiLogin.HOST) &&
                    !response.isHtml() && !needsWebVpnLogin(response.casUrl) &&
                    !XJTULogin.isAuthFailureResponse(text) &&
                    root?.get("data") is JsonObject -> ProbeResult.VALID
                else -> ProbeResult.INVALID
            }
        }
        else -> ProbeResult.INVALID
    }

    suspend fun loginSite(type: LoginType, interactive: Boolean = true): Unit = inSession {
        if (type == LoginType.JIAOCAI) ensureTextbook(interactive, legacy = false) else ensure(type, interactive)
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

    /** Snapshot existing LMS browser login tickets for one exact HTTPS LMS or WebVPN destination. */
    internal suspend fun lmsBrowserCookies(destination: String): List<BrowserCookieInstall> {
        val target = parseLmsWebUrl(destination) ?: return emptyList()
        val host = target.host.lowercase()
        val issuer = destination.substringBefore('#')
        val isGateway = host == WEBVPN_HOST
        if (isGateway) {
            val vpn = gatewayCodec ?: return emptyList()
            val original = vpn.fromVpnUrl(destination) ?: return emptyList()
            val originalUrl = parseLmsWebUrl(original) ?: return emptyList()
            if (originalUrl.host.lowercase() !in LMS_WEB_HOSTS) return emptyList()
            if (vpn.toVpnUrl(original) != destination) return emptyList()
        } else if (host !in LMS_WEB_HOSTS) {
            return emptyList()
        }
        return inSession {
            lock.withLock {
                val login = sites[LoginType.LMS] as? LmsLogin ?: return@withLock emptyList()
                val origins = login.client.isolatedOrigins
                val installs = if (isGateway) {
                    if (origins !is LearningOrigins || !origins.throughVpn) return@withLock emptyList()
                    login.client.officialBrowserCookies(issuer)
                        .mapNotNull { BrowserCookieInstall.forIssuer(issuer, it) }
                } else {
                    if (origins != null) return@withLock emptyList()
                    val pages = buildList {
                        if (host == LmsLogin.HOST) add(issuer)
                        add("https://${XJTULogin.CAS_HOST}/cas/login")
                        add("https://cas.xjtu.edu.cn/cas/login")
                    }
                    val official = pages.flatMap { page ->
                        login.client.officialBrowserCookies(page)
                            .mapNotNull { line -> BrowserCookieInstall.forIssuer(page, line) }
                    }
                    val identityOrigin = "https://identity1.xjtu.edu.cn/"
                    val identityCookies = login.client.schoolWhitelistCookies()
                        .filter { (url, _) -> url == identityOrigin }
                        .mapNotNull { (url, line) -> BrowserCookieInstall.forSchoolHost(url, line) }
                    official + identityCookies
                }
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                installs
            }
        }
    }

    /** Snapshot school-whitelist cookies for the single target site session (matching AppNavHost parity). */
    internal suspend fun schoolWhitelistBrowserCookies(destination: String): List<BrowserCookieInstall> {
        val target = casUrlOrNull(destination)?.takeIf { it.isCasOrigin() } ?: return emptyList()
        val host = target.host.lowercase()
        val isGateway = host == WEBVPN_HOST
        val extra = if (isGateway) emptyList() else listOf(host)
        val allowedHosts = (SCHOOL_COOKIE_HOSTS + extra).map { it.lowercase().removeSuffix(".") }.toSet()
        return inSession {
            val raw = lock.withLock {
                val out = linkedMapOf<Pair<String, String>, String>()
                fun collect(pairs: List<Pair<String, String>>) {
                    for ((url, line) in pairs) {
                        val name = line.substringBefore('=')
                        val attrs = line.substringAfter(';', "").split(';')
                        val domain = attrs.firstOrNull { it.trim().startsWith("Domain=", true) }
                            ?.substringAfter('=')?.trim()?.lowercase().orEmpty()
                        val path = attrs.firstOrNull { it.trim().startsWith("Path=", true) }
                            ?.substringAfter('=')?.trim() ?: "/"
                        val key = url to "$name|$domain|$path"
                        if (key !in out) out[key] = line
                    }
                }
                val preferredSite = (if (isGateway) gatewayCodec?.fromVpnUrl(destination) else destination)
                    ?.let { BrowserDestination(it, "").site }
                    ?.takeIf { it != LoginType.VENUE }
                val targetClient = if (isGateway) {
                    preferredSite?.let { type ->
                        // LibraryLogin reuses the shared client with isolatedOrigins == null.
                        sites[type]?.client?.takeIf { it.isolatedOrigins?.throughVpn == true || type == LoginType.LIBRARY }
                    } ?: sites[LoginType.JWXT]?.client?.takeIf { it.isolatedOrigins?.throughVpn == true }
                        ?: client
                } else {
                    preferredSite?.let { type -> sites[type]?.client?.takeIf { it.isolatedOrigins == null } }
                        ?: sites[LoginType.JWXT]?.client?.takeIf { it.isolatedOrigins == null }
                        ?: client
                }
                collect(targetClient.schoolWhitelistCookies(extra))
                out.entries.mapNotNull { (key, line) ->
                    BrowserCookieInstall.forSchoolHost(key.first, line, allowedHosts)
                }
            }
            currentCoroutineContext().ensureActive()
            lifetime.ensureActive()
            raw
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

    internal suspend fun displayOnCampus(mode: String, online: Boolean?, force: Boolean = false): Boolean? =
        isOnCampus(mode, online, force)

    suspend fun officialServices(): String =
        readAuthenticated(LoginType.YWTB, true, YwtbToken::expired) { site ->
            val token = (site as YwtbLogin).idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
            CasRequest(
                OfficialServicesQuery.URL,
                OfficialServicesQuery.headers(YwtbToken.subject(token)) + (YwtbToken.HEADER to token),
                json = OfficialServicesQuery.BODY,
            )
        }.casText()

    internal suspend fun isOnCampus(mode: String, online: Boolean?, force: Boolean = false): Boolean? = inSession {
        if (online == false) {
            verdicts.clear()
            return@inSession null
        }
        CampusNetworkCheck.forcedOnCampus(mode)?.let { return@inSession it }
        if (!force) cachedOnCampus()?.let { return@inSession it }
        directoryOffCampus(mode) { online }?.not()
    }

    internal suspend fun ensure(type: LoginType, interactive: Boolean, fresh: Boolean = false): XJTULogin =
        withContext(Dispatchers.IO) {
            client.hooks.reminder?.requireSite(type)
            lock.withLock {
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                sites[type]?.let { if (!fresh) return@withLock it }
                if (type == LoginType.LIBRARY && !usesLibraryGateway && webVpnExpired) {
                    // 网关可能已续期但业务页返回非 2xx，先探测再决定是否重新走 CAS 登录网关。
                    val resumed = client.exchange(CasRequest(WEBVPN_LOGIN_URL))
                    if (needsWebVpnLogin(resumed.casUrl)) {
                        val gateway = object : XJTULogin(
                            WEBVPN_LOGIN_URL,
                            client,
                            visitor,
                            key,
                            requireHttpsCredentials = true,
                        ) {
                            override fun postLogin(response: CasResponse) {
                                if (needsWebVpnLogin(response.casUrl)) {
                                    throw IOException("WebVPN 登录没有完成，请重新登录")
                                }
                            }
                        }
                        authenticate(gateway, "webvpn", "WebVPN", interactive)
                    }
                    webVpnExpired = false
                }
                val auth = buildSiteLogin(type, interactive, fresh)
                val viaVpn = auth.client.isolatedOrigins?.throughVpn == true
                preparingRoute({
                    if (gatewayCodec != null && type != LoginType.LIBRARY && type != LoginType.VENUE &&
                        followsCampusNetwork(type.followsNetworkByDefault, allSitesViaWebVpn)
                    ) forgetFailedRoute(viaVpn)
                }) {
                    authenticate(auth, type.name, type.label, interactive)
                }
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
            LoginType.VENUE -> {
                ensureGateway(venueClient, interactive)
                VenueLogin(venueClient, visitor, key, requireHttpsCredentials = true)
            }
            LoginType.LIBRARY -> if (usesLibraryGateway) {
                ensureGateway(libraryClient, interactive)
                webVpnExpired = false
                LibraryLogin(libraryClient, visitor, key, LibraryPages.BASE_URL)
            } else {
                LibraryLogin(client, visitor, key, LIBRARY_GATEWAY)
            }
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
        preparingRoute({ forgetFailedRoute(true) }) { ensureGateway(scoped, interactive) }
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

    internal suspend fun ensureGateway(isolated: CasClient, interactive: Boolean) {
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

    private suspend fun ensureTextbook(interactive: Boolean, legacy: Boolean): Pair<CasClient, JiaocaiLogin> =
        withContext(Dispatchers.IO) {
            lock.withLock {
                lifetime.ensureActive()
                val vpn = resolveTextbookVpn(legacy)
                val session = textbookSession(vpn)
                session.login?.let { return@withLock session.client to it }
                val login = preparingRoute({ if (!legacy) forgetTextbookRoute(session.client) }) {
                    if (vpn) ensureGateway(session.client, interactive)
                    JiaocaiLogin(session.client, visitor, key, requireHttpsCredentials = true).also {
                        authenticate(it, LoginType.JIAOCAI.name, LoginType.JIAOCAI.label, interactive)
                    }
                }
                session.login = login
                validatedAt[login] = validationClock.markNow()
                publishReadySites()
                session.client to login
            }
        }

    private suspend fun resolveTextbookVpn(legacy: Boolean): Boolean {
        val mode = networkMode()
        if (mode != activeTextbookMode) {
            automaticTextbookVpn = null
            activeTextbookMode = mode
            publishReadySites()
        }
        val forced = CampusNetworkCheck.forcedOnCampus(mode)?.not()
        if (legacy && forced == false) throw IOException("旧版教材仅支持经 WebVPN 访问")
        if (legacy) return true
        return forced ?: automaticTextbookVpn ?: run {
            val token = (sites[LoginType.YWTB] as? YwtbLogin)?.idToken
            ((cachedOnCampus(afterSwitchOnly = true) ?: probeOnCampus { token })?.not() ?: textbookNeedsVpn()).also {
                automaticTextbookVpn = it
                publishReadySites()
            }
        }
    }

    // 匿名可达性探测，绝不重发认证表单。
    private suspend fun textbookNeedsVpn(): Boolean = try {
        withTimeoutOrNull(4500) {
            textbookSession(false).client.exchange(CasRequest(JiaocaiLogin.ENTRY), followRedirects = false).code >= 500
        } ?: true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        if (failure !is CasOriginRejected && isReachabilityFailure(failure)) true else throw failure
    }

    private fun isReachabilityFailure(failure: Exception): Boolean =
        classifyNetworkFailure(failure) in setOf(
            NetworkFailure.NO_HOST,
            NetworkFailure.TIMEOUT,
            NetworkFailure.REFUSED,
            NetworkFailure.IO,
        )

    internal suspend fun textbookRequest(
        request: CasRequest,
        followRedirects: Boolean = true,
        sameOriginOnly: Boolean = false,
    ): CasResponse = inSession {
        // 仅允许只读检索表单在重登后重试。
        require(request.json == null && (request.form == null || request.url == Jiaocai1ApiCore.SEARCH_URL))
        val legacy = casUrlOrNull(request.url)?.protocol == URLProtocol.HTTP
        repeat(2) {
            val (isolated, login) = ensureTextbook(interactive = true, legacy = legacy)
            val response = exchangeTextbook(isolated, request, followRedirects, sameOriginOnly)
            currentCoroutineContext().ensureActive()
            if (!isTextbookExpired(isolated, response, followRedirects, sameOriginOnly)) return@inSession response
            dropTextbookLogin(isolated, login)
        }
        throw AuthExpiredException(LoginType.JIAOCAI.label)
    }

    private suspend fun exchangeTextbook(
        isolated: CasClient,
        request: CasRequest,
        followRedirects: Boolean,
        sameOriginOnly: Boolean,
    ): CasResponse = try {
        isolated.exchange(request, followRedirects = followRedirects, sameOriginOnly = sameOriginOnly)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        if (failure !is CasOriginRejected && isReachabilityFailure(failure)) {
            lock.withLock { forgetTextbookRoute(isolated) }
        }
        throw failure
    }

    private fun forgetTextbookRoute(isolated: CasClient) {
        val vpn = automaticTextbookVpn ?: return
        if (textbookSessions[vpn]?.client !== isolated) return
        forgetFailedRoute(vpn)
        automaticTextbookVpn = null
        publishReadySites()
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

    private suspend fun dropTextbookLogin(isolated: CasClient, login: JiaocaiLogin) = lock.withLock {
        validatedAt.remove(login)
        textbookSessions.values.firstOrNull { it.client === isolated && it.login === login }?.login = null
        publishReadySites()
    }

    internal suspend fun authenticate(auth: XJTULogin, siteKey: String, siteLabel: String, interactive: Boolean) {
        val reminder = client.hooks.reminder
        try {
            auth.client.withCasCaller {
                auth.authenticateSite(
                    account.accountId,
                    account.password,
                    siteKey,
                    siteLabel,
                    identityType.value.toXjtuLoginAccountType(),
                    !interactive || reminder != null || client.hooks.accessGuard != null,
                    mfa,
                ) {
                    currentCoroutineContext().ensureActive()
                    lifetime.ensureActive()
                }
            }
        } catch (failure: Exception) {
            // 业务数据源可能捕获登录异常并尝试兜底；后台提醒遇到验证挑战后必须永久终止本轮运行。
            reminder?.stop()
            throw failure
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
                val grant = binding.login?.takeIf { it.isValidAt(now) } ?: preparingRoute({ forgetFailedRoute(vpn) }) {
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
        if (binding.login === grant) {
            forgetFailedRoute(binding.client.isolatedOrigins?.throughVpn == true)
            binding.login = null
        }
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
        allowMediaRedirect: Boolean = false,
        streamHook: CasStreamHook? = null,
    ): CasResponse {
        val target = Url(original.url)
        val site = ensure(type, interactive)
        val isGet = original.form == null && original.json == null
        val request = siteExtension?.prepareRequest(site, original, sameOriginOnly) ?: original
        lifetime.ensureActive()
        val response = exchangeAtSite(
            type,
            site,
            request,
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
                return requestSite(
                    type,
                    original,
                    interactive,
                    retried = true,
                    sameOriginOnly = sameOriginOnly,
                    allowMediaRedirect = allowMediaRedirect,
                    streamHook = streamHook,
                )
            }
            throw AuthExpiredException(type.label)
        }
        if (!sameHost) throw IOException("校园请求跳转到非预期站点")
        if (allowMediaRedirect && lmsMediaLocation(response) != null) return response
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
        if (shouldDropSiteOnFailure(type, failure)) lock.withLock {
            if (sites[type] === site) {
                forgetFailedRoute(type in gatewaySites.value)
                removeSite(type)
            }
        }
        throw failure
    }

    // VPN 在内部换节点可能没有系统通知。仅作废失败路径的提示，下一次业务访问再探测。
    private fun forgetFailedRoute(viaVpn: Boolean) {
        if (CampusNetworkCheck.forcedOnCampus(networkMode()) == null) verdicts.failed(viaVpn)
    }

    // 首次登录失败时尚未发布站点绑定，业务请求的清理逻辑不会运行。
    private inline fun <T> preparingRoute(onFailure: () -> Unit, prepare: () -> T): T = try {
        prepare()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        if (failure !is CasOriginRejected && failure !is AccountSwitchedException &&
            isReachabilityFailure(failure)
        ) onFailure()
        throw failure
    }

    private fun shouldDropSiteOnFailure(type: LoginType, failure: IOException): Boolean =
        followsCampusNetwork(type.followsNetworkByDefault, allSitesViaWebVpn) &&
            failure !is CasOriginRejected &&
            failure !is AccountSwitchedException &&
            CampusNetworkCheck.forcedOnCampus(networkMode()) == null

    private suspend fun onCampusLocked(mode: String): Boolean? =
        CampusNetworkCheck.forcedOnCampus(mode) ?: cachedOnCampus(afterSwitchOnly = true) ?: probeOnCampus {
            (sites[LoginType.YWTB] as? YwtbLogin)?.idToken
        }

    /** A network notification must never replay a business request or authenticate a site. */
    internal suspend fun refreshNetworkRoute(online: () -> Boolean?, current: () -> Boolean) {
        if (networkMode() != SettingsStore.NETWORK_AUTO || !lifetime.isActive) return
        val probe = networkChanges.changed(online() != false) {
            lifetime.isActive && current() && networkMode() == SettingsStore.NETWORK_AUTO && online() != false
        } ?: return
        try {
            probe.join()
        } catch (cancelled: CancellationException) {
            // 页面离开时只取消本次探测，避免干扰随后到达的新事件。
            probe.cancel()
            throw cancelled
        }
    }

    private suspend fun probeOnCampus(currentToken: suspend () -> String?): Boolean? {
        val revision = networkChanges.revision()
        val previous = verdicts.read(false)
        val result = readCampusNetwork(currentToken)
        networkChanges.commit(revision) {
            verdicts.probed(previous, result?.let {
                CampusVerdict(it, Clock.System.now().toEpochMilliseconds(), revision)
            })
        }
        return result.takeIf { networkChanges.revision() == revision }
    }

    private suspend fun readCampusNetwork(currentToken: suspend () -> String?): Boolean? {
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
        return result
    }

    internal suspend fun invalidateSite(type: LoginType, site: XJTULogin) = lock.withLock {
        if (sites[type] === site) removeSite(type)
    }

    internal suspend fun invalidateSite(type: LoginType) = lock.withLock {
        removeSite(type)
    }

    internal fun removeSite(type: LoginType) {
        sites.remove(type)?.let { validatedAt.remove(it) }
        gatewaySites.value -= type
        publishReadySites()
    }

    private fun publishReadySites() {
        ready.value = if (!lifetime.isActive) emptySet() else buildSet {
            addAll(sites.keys)
            if (activeTextbookMode != null && textbookReady()) add(LoginType.JIAOCAI)
        }
    }

    private enum class ProbeResult { VALID, INVALID, ERROR }

    companion object {
        private val WARMABLE_SITES = LoginType.entries.toSet()
        internal const val WEBVPN_HOST = WebVpnUrl.INSTITUTION
        private const val WEBVPN_LOGIN_URL = WebVpnUrl.LOGIN_URL
        private const val LMS_H5_HOST = "lms-h5.xjtu.edu.cn"
        private val LMS_WEB_HOSTS = setOf(LmsLogin.HOST, LMS_H5_HOST)
        // HTTP 图书馆服务的 HTTPS 网关入口。
        const val LIBRARY_GATEWAY =
            "https://$WEBVPN_HOST/http-8086/77726476706e69737468656265737421e2f00f902e322648741c9ce29d51367bae38"

        private fun CasResponse.isHtml(): Boolean =
            casHeader(HttpHeaders.ContentType)?.contains("text/html", ignoreCase = true) == true

        private fun parseJsonObjectOrNull(text: String): JsonObject? =
            if (!text.trimStart().startsWith('{')) null
            else runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

        private fun needsWebVpnLogin(url: Url): Boolean =
            WebVpnUrl.isLoginLanding(url) || XJTULogin.casPath(url) != null

        private fun parseLmsWebUrl(raw: String): Url? {
            if (!raw.startsWith("https://") || raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) {
                return null
            }
            val parsed = casUrlOrNull(raw)?.takeIf { it.isCasOrigin() } ?: return null
            val host = parsed.host.lowercase()
            val authority = raw.drop(8).takeWhile { it !in "/?#" }.lowercase()
            return parsed.takeIf { authority == host || authority == "$host:443" }
        }
    }
}
