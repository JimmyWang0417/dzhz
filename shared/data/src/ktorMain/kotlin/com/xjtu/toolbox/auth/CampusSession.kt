package com.xjtu.toolbox.auth

import com.xjtu.toolbox.lms.LmsAttachment
import com.xjtu.toolbox.emptyroom.LiveRoomQuery
import com.xjtu.toolbox.emptyroom.parseLiveSnapshot
import com.xjtu.toolbox.lms.lmsMediaLocation
import com.xjtu.toolbox.lms.readLmsAttachment
import com.xjtu.toolbox.lms.readLmsMedia
import com.xjtu.toolbox.lms.LmsDownloadBody
import com.xjtu.toolbox.lms.LmsSavedAttachment
import com.xjtu.toolbox.lms.streamLmsAttachment
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.fitness.*
import kotlinx.serialization.json.JsonElement
import com.xjtu.toolbox.library.LibraryBookingQuery
import com.xjtu.toolbox.library.LibraryRequest
import com.xjtu.toolbox.library.LibraryResponse
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.judge.QmsProtocol
import com.xjtu.toolbox.judge.QmsRequest
import com.xjtu.toolbox.ss.SsActivityRequest
import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.AttendanceRead
import com.xjtu.toolbox.pay.PaymentEndpoint
import com.xjtu.toolbox.hello.HelloLogin
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.hello.HelloProfileQuery
import com.xjtu.toolbox.hello.parseHelloProfile
import com.xjtu.toolbox.profile.studentInfoDoc
import com.xjtu.toolbox.inbox.SchoolInboxEndpoint
import com.xjtu.toolbox.inbox.SchoolInboxResponse
import com.xjtu.toolbox.account.AccountVerification
import com.xjtu.toolbox.account.BrowserCookieInstall
import com.xjtu.toolbox.account.freshRsaPublicKey
import com.xjtu.toolbox.card.CampusCardContract
import com.xjtu.toolbox.card.CampusCardReply
import com.xjtu.toolbox.coupon.CouponFilter
import com.xjtu.toolbox.coupon.CouponProtocol
import com.xjtu.toolbox.iclassface.IclassfaceLogin
import com.xjtu.toolbox.jwapp.JwappEndpoints
import com.xjtu.toolbox.lms.LmsIndexProfile
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.lms.LmsMessageApi
import com.xjtu.toolbox.ywtb.YwtbProfile
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.webvpn.WebVpnUrl
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.jiaocai.JiaocaiLogin
import com.xjtu.toolbox.platform.NetworkFailure
import com.xjtu.toolbox.platform.classifyNetworkFailure
import com.xjtu.toolbox.settings.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.xjtu.toolbox.platform.secureRandomInt
import com.xjtu.toolbox.util.toHex
import io.ktor.client.HttpClient
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Clock
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Campus services and the isolated textbook jars belong to one committed account. */
internal class CampusSession(
    val account: Account,
    private val mfa: MfaCoordinator,
    private val client: CasClient,
    private val textbookClientFactory: ((Boolean) -> CasClient)? = null,
    private val venueClientFactory: (() -> CasClient)? = null,
    private val classroomClientFactory: ((Boolean) -> CasClient)? = null,
    private val gatewayCodec: WebVpnCodec? = null,
    private val gatewayFactory: ((RestrictedCasOrigins) -> CasClient)? = null,
    private val allSitesViaWebVpn: Boolean = false,
    private val validationClock: TimeSource = TimeSource.Monotonic,
    private val networkMode: () -> String = { SettingsStore().networkMode },
) {
    private val lock = Mutex()
    private val identityType = MutableStateFlow(account.accountType)

    fun applyIdentityType(type: AccountType) { identityType.value = type }

    internal fun usesNetworkMode(mode: String, allSites: Boolean = allSitesViaWebVpn) =
        networkMode() == mode && allSitesViaWebVpn == allSites

    suspend fun fetchProfile() = inSession {
        val auth = ensure(LoginType.YWTB, interactive = false) as YwtbLogin
        val token = auth.idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
        val response = exchangeAtSite(LoginType.YWTB, auth, CasRequest(
            YwtbProfile.URL, YwtbProfile.headers + (YwtbToken.HEADER to token),
        ), followRedirects = false)
        if (response.code in 300..399 || response.casUrl != Url(YwtbProfile.URL) || response.code == 401) {
            invalidateSite(LoginType.YWTB, auth)
            throw AuthExpiredException()
        }
        YwtbProfile.parse(response.code, response.casText())
    }

    private val sites = mutableMapOf<LoginType, XJTULogin>()
    private val validatedAt = mutableMapOf<XJTULogin, TimeMark>()
    private val visitor = account.fpVisitorId ?: ByteArray(16) { secureRandomInt(256).toByte() }.toHex()
    private var key = account.freshRsaPublicKey(Clock.System.now().toEpochMilliseconds())
    private var webVpnExpired = false
    private val lifetime = Job()
    private val gatewayTickets = AccountGatewayTickets().also { tickets ->
        lifetime.invokeOnCompletion { tickets.close() }
    }

    // Only access under lock. Cookies and credentials stay with one account, site and transport.
    private class SiteBinding<T>(val client: CasClient) {
        var login: T? = null
    }

    private fun <T> MutableMap<Boolean, SiteBinding<T>>.binding(
        vpn: Boolean, factory: ((Boolean) -> CasClient)?,
    ): SiteBinding<T> = getOrPut(vpn) {
        val isolated = checkNotNull(factory)(vpn)
        lifetime.invokeOnCompletion { isolated.close() }
        check(isolated.isolatedOrigins?.throughVpn == vpn)
        SiteBinding(isolated)
    }

    private val textbookSessions = mutableMapOf<Boolean, SiteBinding<JiaocaiLogin>>()
    private var automaticTextbookVpn: Boolean? = null
    private var activeTextbookMode: String? = null

    private fun textbookSession(vpn: Boolean) = textbookSessions.binding(vpn, textbookClientFactory)

    fun close() {
        lifetime.cancel()
        ready.value = emptySet()
        hello.value = null
        client.close()
    }

    internal suspend fun <T> inSession(block: suspend () -> T): T = coroutineScope {
        // Keep the caller as parent and let closing the session cancel this operation as well.
        val operation = coroutineContext.job
        val registration = lifetime.invokeOnCompletion { operation.cancel() }
        try {
            operation.ensureActive()
            client.reminder?.checkActive()
            block()
        } finally {
            registration.dispose()
        }
    }

    suspend fun verify(includeYwtb: Boolean): AccountVerification = inSession {
        ensure(LoginType.JWXT, interactive = true, fresh = true)
        if (includeYwtb) ensure(LoginType.YWTB, interactive = true)
        AccountVerification(fpVisitorId = visitor, rsaPublicKey = key)
    }

    // Published only after login. Browser routing must follow the active account's site session.
    private val gatewaySites = MutableStateFlow(emptySet<LoginType>())
    internal fun browserUsesGateway(type: LoginType): Boolean =
        lifetime.isActive && (type == LoginType.LIBRARY || type == LoginType.VENUE || type in gatewaySites.value)

    // A login may hold the mutex while waiting for MFA. Publish only committed
    // site changes so a concurrent login cannot blank the other status indicators.
    private val ready = MutableStateFlow(emptySet<LoginType>())
    internal val readySites = ready.asStateFlow()

    private fun textbookReady() = currentTextbookLogin() != null

    private fun currentTextbookLogin(): JiaocaiLogin? {
        val mode = networkMode()
        val vpn = CampusNetworkCheck.forcedOnCampus(mode)?.not() ?: automaticTextbookVpn
        return if (mode == activeTextbookMode && vpn != null) textbookSessions[vpn]?.login else null
    }

    private fun publishReadySites() {
        ready.value = buildSet {
            addAll(sites.keys)
            if (activeTextbookMode != null && textbookReady()) add(LoginType.JIAOCAI)
        }
        if (!lifetime.isActive) ready.value = emptySet()
    }

    private fun removeSite(type: LoginType) {
        sites.remove(type)?.let { validatedAt.remove(it) }
        gatewaySites.value -= type
        publishReadySites()
    }

    fun isSiteReady(type: LoginType): Boolean = checkSite(type) { true }

    fun recentlyValidated(type: LoginType): Boolean = checkSite(type) { login ->
        validatedAt[login]?.let { isRecentSiteValidation(it.elapsedNow().inWholeMilliseconds) } == true
    }

    private inline fun checkSite(type: LoginType, matches: (XJTULogin) -> Boolean): Boolean {
        if (!lock.tryLock()) return false
        return try {
            val login = if (type == LoginType.JIAOCAI) currentTextbookLogin() else sites[type]
            lifetime.isActive && login != null && matches(login)
        } finally { lock.unlock() }
    }

    private var webVpnValidatedAt: TimeMark? = null

    /**
     * 预热常用站点并在校外/WebVPN 模式下静默保活网关票据。
     * 严格非交互：不会弹出 MFA、不会替用户首次登录，非取消异常静默吞掉。
     */
    internal suspend fun warmUp(types: List<LoginType>) = inSession {
        if (client.reminder != null) return@inSession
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
        if (renewOnMiss && client.reminder != null) return@inSession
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
        if (client.reminder != null) return@inSession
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
        client.reminder == null &&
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
            return client.hasLoginTicket(WEBVPN_LOGIN_URL)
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
            if (type == LoginType.LIBRARY) webVpnExpired = true
        }
    }

    private suspend fun silentRenew(type: LoginType) {
        if (client.reminder != null || !lifetime.isActive) return
        if (CasGate.blockedReason(account.accountId to account.password) != null) return
        try {
            if (type == LoginType.JIAOCAI) ensureTextbook(interactive = false)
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
            val probeUrl = "$LIBRARY_GATEWAY/seat/"
            val gatewayPrefix = Url(LIBRARY_GATEWAY).encodedPath.trimEnd('/') + "/"
            val response = transport.exchange(
                CasRequest(probeUrl, mapOf(HttpHeaders.Referrer to probeUrl)),
                followRedirects = false,
            )
            val text = response.casText()
            when {
                response.code >= 500 -> ProbeResult.ERROR
                response.code == 200 &&
                    response.casUrl.host.equals(WEBVPN_HOST, ignoreCase = true) &&
                    response.casUrl.encodedPath.startsWith(gatewayPrefix) &&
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

    suspend fun loginSite(type: LoginType, interactive: Boolean = true) = inSession {
        if (type == LoginType.JIAOCAI) ensureTextbook(interactive) else ensure(type, interactive)
        Unit
    }

    private suspend fun authenticate(auth: XJTULogin, siteKey: String, siteLabel: String, interactive: Boolean) {
        val reminder = client.reminder
        try {
            auth.client.withCasCaller {
                auth.authenticateSite(account.accountId, account.password, siteKey, siteLabel,
                    identityType.value.toXjtuLoginAccountType(), !interactive || reminder != null, mfa) {
                    currentCoroutineContext().ensureActive()
                    lifetime.ensureActive()
                }
            }
        } catch (failure: Exception) {
            // A source may catch login failures and try a fallback. Never retry a challenge in this run.
            reminder?.stop()
            throw failure
        }
        currentCoroutineContext().ensureActive()
        key = auth.getRsaPublicKey() ?: key
    }

    private suspend fun ensure(type: LoginType, interactive: Boolean, fresh: Boolean = false) =
        withContext(Dispatchers.IO) {
            client.reminder?.requireSite(type)
            lock.withLock {
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                sites[type]?.let { return@withLock it }

                if (type == LoginType.LIBRARY && webVpnExpired) {
                    // As in the APK, the gateway can resume yet land on a business page with a non-2xx status.
                    val resumed = client.exchange(CasRequest(WEBVPN_LOGIN_URL))
                    if (needsWebVpnLogin(resumed.casUrl)) {
                        val gateway = object : XJTULogin(WEBVPN_LOGIN_URL, client, visitor, key) {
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
                // Bind a login and its allowed origins together. Direct mode never creates a gateway client.
                suspend fun transport(
                    origins: (WebVpnCodec) -> RestrictedCasOrigins,
                    jar: LoginType = type,
                ): CasClient {
                    if (!followsCampusNetwork(type.followsNetworkByDefault, allSitesViaWebVpn)) return client
                    val mode = networkMode()
                    val onCampus = if (gatewayCodec == null) CampusNetworkCheck.forcedOnCampus(mode) else onCampusLocked(mode)
                    if (onCampus != false) return client
                    val scoped = gateways.getOrPut(jar) { gateway(origins) }.value
                    ensureGateway(scoped, interactive)
                    return scoped
                }
                val auth = when (type) {
                    LoginType.VENUE -> {
                        ensureGateway(venueClient, interactive)
                        VenueLogin(venueClient, visitor, key, requireHttpsCredentials = true)
                    }
                    LoginType.SS -> SsLogin(transport(::SsOrigins), visitor, key)
                    LoginType.JWXT -> JwxtLogin(transport({ AcademicOrigins(type, it) }), visitor, key, allowExistingSession = !fresh)
                    LoginType.JWAPP -> JwappLogin(transport({ AcademicOrigins(type, it) }), visitor, key)
                    LoginType.YWTB -> YwtbLogin(transport({ AcademicOrigins(type, it) }), visitor, key)
                    LoginType.LMS -> LmsLogin(transport({ LearningOrigins(type, it) }), visitor, key)
                    LoginType.DZPZ -> DzpzLogin(transport({ LearningOrigins(type, it) }), visitor, key)
                    LoginType.CAMPUS_CARD -> CampusCardLogin(transport({ CampusLifeOrigins(type, it) }), visitor)
                    LoginType.QMS -> LandingCasLogin(
                        QmsProtocol.LOGIN_URL, QmsProtocol.HOST,
                        transport(::QmsOrigins), visitor, key,
                        requireHttpsCredentials = true,
                    )
                    LoginType.ATTENDANCE -> AttendanceLogin(transport(::AttendanceOrigins), visitor, key, identityType.value.toXjtuLoginAccountType())
                    LoginType.ICLASSFACE -> com.xjtu.toolbox.iclassface.IclassfaceLogin(transport(::AttendanceOrigins, LoginType.ATTENDANCE), visitor, key)
                    LoginType.COUPON -> CouponLogin(transport({ CampusLifeOrigins(type, it) }), visitor, key)
                    LoginType.FITNESS -> KtorFitnessLogin(transport({ CampusLifeOrigins(type, it) }), visitor, key)
                    LoginType.LIBRARY -> LibraryLogin(client, visitor, key, LIBRARY_GATEWAY)
                    LoginType.JIAOCAI -> error("教材使用独立会话")
                }
                authenticate(auth, type.name, type.label, interactive)
                sites[type] = auth
                validatedAt[auth] = validationClock.markNow()
                publishReadySites()
                if (auth.client.isolatedOrigins?.throughVpn == true) gatewaySites.value += type
                else gatewaySites.value -= type
                auth
            }
        }

    private suspend fun ensureGateway(isolated: CasClient, interactive: Boolean) {
        val landing = isolated.exchange(CasRequest(WEBVPN_LOGIN_URL))
        if (!needsWebVpnLogin(landing.casUrl)) return
        val gateway = object : XJTULogin(WEBVPN_LOGIN_URL, isolated, visitor, key,
            requireHttpsCredentials = true) {
            override fun postLogin(response: CasResponse) {
                if (needsWebVpnLogin(response.casUrl)) throw AuthExpiredException("WebVPN")
            }
        }
        authenticate(gateway, "webvpn", "WebVPN", interactive)
    }

    // Reuse the routing and lifetime logic, not the business cookies: the gateway
    // exposes several different logical sites under one physical host.
    private fun gateway(origins: (WebVpnCodec) -> RestrictedCasOrigins) = lazy {
        val policy = origins(gatewayCodec ?: throw IOException("WebVPN 未配置"))
        val scoped = gatewayFactory?.invoke(policy)
            ?: CasClient.create(cookies = gatewayTickets.siteStorage(), isolatedOrigins = policy)
        (client.reminder?.let { scoped.guardedBy(it) } ?: scoped).also { isolated ->
            lifetime.invokeOnCompletion { isolated.close() }
            check(isolated.isolatedOrigins === policy)
        }
    }

    private val gateways = mutableMapOf<LoginType, Lazy<CasClient>>()

    // Callers hold the session mutex. A forced mode never starts a network check.
    private suspend fun onCampusLocked(mode: String): Boolean? =
        CampusNetworkCheck.forcedOnCampus(mode) ?: probeOnCampus {
            (sites[LoginType.YWTB] as? YwtbLogin)?.idToken
        }

    private suspend fun invalidateSite(type: LoginType, site: XJTULogin) = lock.withLock {
        if (sites[type] === site) {
            removeSite(type)
        }
    }

    // A network change can strand a cached session. Re-evaluate on the next request,
    // never replay a failed exchange or replace a newer login from a concurrent caller.
    private suspend fun exchangeAtSite(
        type: LoginType, site: XJTULogin, request: CasRequest, followRedirects: Boolean,
        bodyMethod: HttpMethod = HttpMethod.Post,
        sameOriginOnly: Boolean = false,
        lmsDownload: LmsDownloadBody? = null,
    ): CasResponse = try {
        val transport = if (site.client.isolatedOrigins == null) client else site.client
        transport.exchange(request, followRedirects = followRedirects, bodyMethod = bodyMethod,
            sameOriginOnly = sameOriginOnly, lmsDownload = lmsDownload)
    } catch (failure: IOException) {
        currentCoroutineContext().ensureActive()
        if (followsCampusNetwork(type.followsNetworkByDefault, allSitesViaWebVpn) &&
            failure !is CasOriginRejected && failure !is AccountSwitchedException &&
            CampusNetworkCheck.forcedOnCampus(networkMode()) == null) {
            invalidateSite(type, site)
        }
        throw failure
    }

    internal suspend fun portalSchedule(interactive: Boolean) = inSession {
        val site = ensure(LoginType.ATTENDANCE, interactive)
        val portal = site.client
        var renewed = false
        com.xjtu.toolbox.attendance.KqPortalProtocol.currentSemester { request ->
            val follow = request.url == AttendanceLogin.LOGIN_URL
            val result = exchangeAtSite(LoginType.ATTENDANCE, site, request, follow)
            if (!renewed && request.json == null && request.form == null &&
                (portal.isolatedOrigins as? AttendanceOrigins)?.requiresLogin(result) == true) {
                renewed = true
                lock.withLock { ensureGateway(portal, interactive) }
                exchangeAtSite(LoginType.ATTENDANCE, site, request, follow)
            } else result
        }
    }

    private val classroomSessions = mutableMapOf<Boolean, SiteBinding<JsGrant>>()

    private suspend fun classroomSession(interactive: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            lifetime.ensureActive()
            val mode = networkMode()
            val now = Clock.System.now().toEpochMilliseconds()
            fun JsGrant.valid() = JsLogin.validUntil(obtainedAtMs + timeoutSeconds * 1000L, now)
            // Reuse a route only for the lifetime of its grant. A renewal may happen off campus.
            val vpn = CampusNetworkCheck.forcedOnCampus(mode)?.not()
                ?: classroomSessions.entries.singleOrNull { it.value.login?.valid() == true }?.key
                ?: (onCampusLocked(mode) != true)
            val binding = classroomSessions.binding(vpn, classroomClientFactory)
            check(binding.client.isolatedOrigins is ClassroomOrigins)
            val grant = binding.login?.takeIf { it.valid() } ?: run {
                if (vpn) ensureGateway(binding.client, interactive)
                val login = JsLogin(binding.client, visitor, key)
                authenticate(login, "js", "智慧教室平台", interactive)
                checkNotNull(login.grantOrNull).also { binding.login = it }
            }
            binding to grant
        }
    }

    private suspend fun classroomRead(
        binding: SiteBinding<JsGrant>, grant: JsGrant, request: CasRequest,
    ): Pair<Int, String> {
        require(request.form == null && (if (request.json == null) request.url in LiveRoomQuery.urls
            else request.url == JsLogin.SCHEDULE_URL))
        suspend fun invalidate() = lock.withLock {
            if (binding.login === grant) binding.login = null
        }
        val headers = request.headers + mapOf(
            JsLogin.TOKEN_HEADER to grant.token, JsLogin.SYSTEM_HEADER to JsLogin.SYSTEM_VALUE,
        )
        val response = try {
            binding.client.exchange(
                CasRequest(request.url, headers, json = request.json), followRedirects = false,
            )
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            if (failure !is CasOriginRejected && failure !is AccountSwitchedException) invalidate()
            throw failure
        }
        val body = response.text
        if (response.code in 300..399 || response.code == 401 || response.code == 403 ||
            JsLogin.expiredBody(body) || XJTULogin.isAuthFailureResponse(body)) {
            invalidate()
            throw AuthExpiredException("智慧教室平台")
        }
        return response.code to body
    }

    internal suspend fun classroomSchedule(term: String, interactive: Boolean) = inSession {
        val (binding, grant) = classroomSession(interactive)
        com.xjtu.toolbox.schedule.JsScheduleCore { request ->
            classroomRead(binding, grant, request)
        }.getSchedule(term)
    }

    internal suspend fun liveRooms(campus: String, interactive: Boolean) = inSession {
        require(client.reminder == null)
        val request = LiveRoomQuery.request(campus)
        val (binding, grant) = classroomSession(interactive)
        val (code, body) = classroomRead(binding, grant, request)
        if (code !in 200..299) throw IOException("实时状态请求失败：HTTP $code")
        parseLiveSnapshot(campus, body, Clock.System.now().toEpochMilliseconds())
    }

    private val venueClientLazy = lazy {
        checkNotNull(venueClientFactory).invoke().also { isolated ->
            check(isolated.isolatedOrigins is VenueOrigins)
            lifetime.invokeOnCompletion { isolated.close() }
        }
    }
    private val venueClient get() = venueClientLazy.value

    /** Snapshot an existing venue gateway ticket only for the order's initial OAuth hop. */
    internal suspend fun venueBrowserCookies(url: String): List<String> = inSession {
        lock.withLock {
            val login = sites[LoginType.VENUE] as? VenueLogin ?: return@withLock emptyList()
            val origins = login.client.isolatedOrigins as? VenueOrigins ?: return@withLock emptyList()
            val target = origins.wire(Url(VenueLogin.VENUE_OAUTH_URL)) ?: return@withLock emptyList()
            if (target.host != WebVpnUrl.INSTITUTION || url != target.toString()) return@withLock emptyList()
            val ticket = login.client.officialBrowserCookies(url).singleOrNull()
            currentCoroutineContext().ensureActive()
            lifetime.ensureActive()
            listOfNotNull(ticket)
        }
    }

    internal suspend fun venueRequest(request: CasRequest): CasResponse = inSession {
        VenueOrigins.checkBusinessRequest(request)
        repeat(2) { attempt ->
            val auth = ensure(LoginType.VENUE, interactive = true)
            val response = auth.client.exchange(request, followRedirects = false)
            if (!(auth.client.isolatedOrigins as VenueOrigins).expired(response)) {
                if (response.code in 300..399) throw CasOriginRejected()
                return@inSession response
            }
            lock.withLock { if (sites[LoginType.VENUE] === auth) removeSite(LoginType.VENUE) }
            if (attempt != 0 || !VenueEndpoint.canReplay(request)) throw AuthExpiredException("体育场馆")
        }
        throw AuthExpiredException("体育场馆")
    }

    private suspend fun ensureTextbook(
        interactive: Boolean,
        legacy: Boolean = false,
    ): Pair<CasClient, JiaocaiLogin> = withContext(Dispatchers.IO) {
        lock.withLock {
            lifetime.ensureActive()
            val mode = networkMode()
            if (mode != activeTextbookMode) {
                automaticTextbookVpn = null
                activeTextbookMode = mode
                publishReadySites()
            }
            val forced = CampusNetworkCheck.forcedOnCampus(mode)?.not()
            if (legacy && forced == false) throw IOException("旧版教材仅支持经 WebVPN 访问")
            val vpn = legacy || (forced ?: automaticTextbookVpn ?: run {
                val token = (sites[LoginType.YWTB] as? YwtbLogin)?.idToken
                (probeOnCampus { token }?.not() ?: textbookNeedsVpn()).also { automaticTextbookVpn = it; publishReadySites() }
            })
            val session = textbookSession(vpn)
            session.login?.let { return@withLock session.client to it }
            if (vpn) ensureGateway(session.client, interactive)
            val login = JiaocaiLogin(session.client, visitor, key, requireHttpsCredentials = true)
            authenticate(login, LoginType.JIAOCAI.name, LoginType.JIAOCAI.label, interactive)
            session.login = login
            validatedAt[login] = validationClock.markNow()
            publishReadySites()
            session.client to login
        }
    }

    // The anonymous reachability check never resubmits an authentication form.
    private suspend fun textbookNeedsVpn(): Boolean = try {
        withTimeoutOrNull(4500) {
            textbookSession(false).client.exchange(CasRequest(JiaocaiLogin.ENTRY), followRedirects = false).code >= 500
        } ?: true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        when (classifyNetworkFailure(failure)) {
            NetworkFailure.NO_HOST, NetworkFailure.TIMEOUT, NetworkFailure.REFUSED, NetworkFailure.IO ->
                if (failure is CasOriginRejected) throw failure else true
            else -> throw failure
        }
    }

    internal suspend fun textbookRequest(
        request: CasRequest,
        followRedirects: Boolean = true,
        sameOriginOnly: Boolean = false,
    ): CasResponse = inSession {
        // Only the read-only search form may be replayed after reauthentication.
        require(request.json == null && (request.form == null ||
            request.url == com.xjtu.toolbox.jiaocai1.Jiaocai1ApiCore.SEARCH_URL))
        val legacy = casUrlOrNull(request.url)?.protocol == URLProtocol.HTTP
        repeat(2) {
            val (isolated, login) = ensureTextbook(interactive = true, legacy = legacy)
            val response = try {
                isolated.exchange(request, followRedirects = followRedirects, sameOriginOnly = sameOriginOnly)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (failure !is CasOriginRejected && classifyNetworkFailure(failure) in listOf(
                        NetworkFailure.NO_HOST, NetworkFailure.TIMEOUT, NetworkFailure.REFUSED, NetworkFailure.IO,
                    )
                ) lock.withLock { automaticTextbookVpn = null; publishReadySites() }
                throw failure
            }
            currentCoroutineContext().ensureActive()
            val redirect = if ((!followRedirects || sameOriginOnly) && response.code in 300..399) {
                response.casHeader(HttpHeaders.Location)?.let(response.requestUrl::casResolve)
                    ?.let { isolated.isolatedOrigins?.wire(it) }
                    ?.let { isolated.isolatedOrigins?.logical(it) }
            } else null
            val body = response.casBytes()
            val html = body.decodeToString(endIndex = minOf(body.size, 64 * 1024))
            val expired = response.code == 401 || needsWebVpnLogin(response.casUrl) ||
                redirect?.let(::needsWebVpnLogin) == true ||
                (html.trimStart().startsWith('<') && CasLoginPages.isAuthFailureResponse(html))
            if (!expired) return@inSession response
            lock.withLock {
                validatedAt.remove(login)
                textbookSessions.values.firstOrNull { it.client === isolated && it.login === login }?.login = null
                publishReadySites()
            }
        }
        throw AuthExpiredException(LoginType.JIAOCAI.label)
    }

    // Only these read-only API calls may repeat their POST after a confirmed
    // expiry. Rebuild every identity header from the new session on each attempt.
    private suspend fun readAuthenticated(
        type: LoginType,
        interactive: Boolean,
        expired: (String) -> Boolean,
        request: (XJTULogin) -> CasRequest,
    ): CasResponse = inSession {
        repeat(2) {
            val site = ensure(type, interactive)
            val response = exchangeAtSite(type, site, request(site), followRedirects = false)
            currentCoroutineContext().ensureActive()
            val text = response.casText()
            // Never follow authenticated redirects. Only a known CAS landing justifies renewal.
            if ((site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true ||
                response.isCasLoginRedirect() || response.code == 401 || response.code == 403 ||
                (response.code in 200..299 && (expired(text) || (text.trimStart().startsWith('<') &&
                    CasLoginPages.isAuthFailureResponse(text))))) {
                invalidateSite(type, site)
            } else {
                if (response.code !in 200..299) throw CampusHttpError(response.code)
                return@inSession response
            }
        }
        throw AuthExpiredException(type.label)
    }

    private fun CasResponse.isCasLoginRedirect(): Boolean {
        if (code !in setOf(301, 302, 303, 307, 308)) return false
        val dest = casHeader(HttpHeaders.Location)?.let(casUrl::casResolve) ?: return false
        return dest.isCasOrigin() && XJTULogin.isCasLoginUrl(dest)
    }

    internal suspend fun qms(query: QmsRequest, interactive: Boolean): Pair<Int, String> =
        sessionApi(LoginType.QMS, interactive, query.readOnly, query.request, HttpMethod.parse(query.method))

    internal suspend fun activityCall(query: SsActivityRequest, interactive: Boolean = true): Pair<Int, String> =
        sessionApi(LoginType.SS, interactive, query.readOnly, query.request, HttpMethod.Post)

    internal suspend fun schoolBrowserCookies(url: String): List<String> {
        val vpn = gatewayCodec ?: return emptyList()
        val original = vpn.fromVpnUrl(url) ?: return emptyList()
        if (!com.xjtu.toolbox.home.EnrollmentCertificate.matches(original)) return activityBrowserCookies(url)
        if (vpn.toVpnUrl(original) != url) return emptyList()
        return inSession {
            lock.withLock {
                val source = sites[LoginType.DZPZ]?.client ?: return@withLock emptyList()
                if (source.isolatedOrigins?.throughVpn != true) return@withLock emptyList()
                source.officialBrowserCookies(url.substringBefore('#')).also { lifetime.ensureActive() }
            }
        }
    }

    /** The group-registration page alone can receive the active SS gateway ticket. */
    internal suspend fun activityBrowserCookies(url: String): List<String> = inSession {
        lock.withLock {
            val login = sites[LoginType.SS] as? SsLogin ?: return@withLock emptyList()
            val policy = login.client.isolatedOrigins as? SsOrigins ?: return@withLock emptyList()
            val index = policy.wire(Url(SsActivityApi.ACTIVITY_INDEX)) ?: return@withLock emptyList()
            val rawId = url.substringAfter(index.toString() + SsActivityApi.DETAIL_FRAGMENT, "")
            val id = com.xjtu.toolbox.util.decodeUrlComponentOrNull(rawId) ?: return@withLock emptyList()
            if (id.isBlank() || gatewayCodec?.toVpnUrl(SsActivityApi.detailWebUrl(id)) != url) {
                return@withLock emptyList()
            }
            val ticket = login.client.officialBrowserCookies(index.toString()).singleOrNull()
            lifetime.ensureActive()
            listOfNotNull(ticket)
        }
    }

    internal suspend fun activityCover(url: String, referer: String): ByteArray? = inSession {
        if (!casAtSite(url, SsLogin.HOST) || referer != SsLogin.APP_INDEX) return@inSession null
        val site = ensure(LoginType.SS, interactive = false)
        if (site.client.isolatedOrigins is SsOrigins && !SsOrigins.acceptsCover(Url(url))) return@inSession null
        val response = exchangeAtSite(LoginType.SS, site, CasRequest(url, mapOf("Referer" to referer)), followRedirects = false)
        currentCoroutineContext().ensureActive()
        response.casBytes().takeIf { response.code == 200 &&
            response.casHeader(HttpHeaders.ContentType)?.startsWith("image/", ignoreCase = true) == true }
    }

    /** 仅允许已知只读操作续登后重试一次，包括智慧社区的表单查询。写入一律不重发。 */
    private suspend fun sessionApi(
        type: LoginType, interactive: Boolean, read: Boolean, request: CasRequest, method: HttpMethod,
    ): Pair<Int, String> = inSession {
        require(read || interactive)
        repeat(if (read) 2 else 1) {
            val site = ensure(type, interactive)
            val response = exchangeAtSite(
                type, site, request, followRedirects = false,
                bodyMethod = if (method == HttpMethod.Get) HttpMethod.Post else method,
            )
            currentCoroutineContext().ensureActive()
            val text = response.casText()
            if ((site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true ||
                response.isCasLoginRedirect() || response.code == 401 || response.code == 403 ||
                (response.code in 200..299 && (response.casHeader(HttpHeaders.ContentType)
                    ?.contains("text/html", ignoreCase = true) == true || text.trimStart().startsWith('<')))) {
                invalidateSite(type, site)
            } else {
                if (response.code in 300..399) throw CampusHttpError(response.code)
                // 复用用户已发起的同一只读请求，不为预热再发一次，也不把列表、写入或旧登录当作探活。
                if (read && site is SsLogin && request.url == SsLogin.MY_APPLICATIONS_URL &&
                    SsLogin.validatesSession(response, text) && lock.tryLock()
                ) {
                    try {
                        currentCoroutineContext().ensureActive()
                        if (lifetime.isActive && sites[type] === site) validatedAt[site] = validationClock.markNow()
                    } finally {
                        lock.unlock()
                    }
                }
                return@inSession response.code to text
            }
        }
        throw AuthExpiredException(type.label)
    }

    internal suspend fun attendanceRead(endpoint: AttendanceRead, json: String?, interactive: Boolean = true): Pair<Int, String> {
        require(endpoint.paged == (json != null))
        val response = readAuthenticated(LoginType.ATTENDANCE, interactive, AttendanceLogin::isExpired) { auth ->
            val site = auth as AttendanceLogin
            val token = site.authToken ?: throw AuthExpiredException(LoginType.ATTENDANCE.label)
            val base = site.resolvedBaseUrl ?: AttendanceLogin.BASE_URL
            CasRequest(base + endpoint.path, mapOf(
                AttendanceLogin.TOKEN_HEADER to token, AttendanceLogin.SYSTEM_HEADER to AttendanceLogin.SYSTEM_VALUE,
            ), json = json)
        }
        return response.code to response.casText()
    }

    internal suspend fun checkinRecords(request: CasRequest, interactive: Boolean): CasResponse {
        val url = com.xjtu.toolbox.iclassface.IclassfaceLogin.CHECKIN_URL
        require(request.url == url && request.headers == mapOf("Referer" to url))
        val field = requireNotNull(request.form?.singleOrNull())
        require(field.first == "date" && kotlinx.datetime.LocalDate.parse(field.second).toString() == field.second)
        return readAuthenticated(LoginType.ICLASSFACE, interactive, XJTULogin::isAuthFailureResponse) { request }
    }

    private val webSso = Mutex()
    private var webSsoMark: Pair<YwtbLogin, Long>? = null

    private suspend fun ensureWebSso(forBrowser: Boolean): YwtbLogin = webSso.withLock {
        val type = LoginType.YWTB
        var site = ensure(type, interactive = true) as YwtbLogin
        val mark = webSsoMark
        if (mark?.first === site && YwtbLogin.webSsoFresh(mark.second, elapsedRealtimeMs())) {
            return@withLock site
        }
        val probe = try {
            exchangeAtSite(type, site, CasRequest(YwtbLogin.YWTB_LOGIN_URL), followRedirects = true)
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            return@withLock site
        }
        // A failed browser probe is inconclusive. Leave the login and freshness mark alone.
        if (forBrowser && probe.code !in 200..299) return@withLock site
        if (!YwtbLogin.webSsoAlive(probe.casUrl)) {
            invalidateSite(type, site)
            site = ensure(type, interactive = true) as YwtbLogin
        }
        webSsoMark = site to elapsedRealtimeMs()
        site
    }

    /** Foreground only: opening the official services directory or tapping a campus website. */
    internal suspend fun prepareBrowserSso(): Unit = inSession {
        ensureWebSso(forBrowser = true)
        Unit
    }

    /** LMS has its own identity1 PKCE browser session and must not use the YWTB probe. */
    internal suspend fun prepareLmsBrowserSso(): Unit = inSession {
        lmsWebSso.withLock {
            val site = ensure(LoginType.LMS, interactive = true)
            val alive = try {
                val response = site.client.exchange(
                    CasRequest(LmsLogin.Pkce.create().authorizeUrl()),
                    followRedirects = true,
                )
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                response.casUrl.host.equals(LmsLogin.HOST, ignoreCase = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                // A failed probe is inconclusive. The browser can still complete its own sign-in.
                return@withLock
            }
            if (!alive) {
                invalidateSite(LoginType.LMS, site)
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                ensure(LoginType.LMS, interactive = true)
            }
            currentCoroutineContext().ensureActive()
            lifetime.ensureActive()
        }
    }

    private val lmsWebSso = Mutex()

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
                    pages.flatMap { page ->
                        login.client.officialBrowserCookies(page)
                            .mapNotNull { line -> BrowserCookieInstall.forIssuer(page, line) }
                    }
                }
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                installs
            }
        }
    }

    /** 首次进入和确认时都核对当前会话。扫码、预确认和授权均不重放、不跟跳转。 */
    internal suspend fun qrCall(call: CasQrLogin.Request): CasQrLogin.Response = inSession {
        val type = LoginType.YWTB
        val owner = ensureWebSso(forBrowser = false)
        val token = owner.idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
        currentCoroutineContext().ensureActive()
        val response = exchangeAtSite(type, owner,
            CasRequest(call.url, call.headers + (YwtbToken.HEADER to token),
                form = if (call.confirm) emptyList() else null),
            followRedirects = false,
        )
        val expired = response.code == 401 || response.isCasLoginRedirect() ||
            (owner.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true
        if (expired) {
            invalidateSite(type, owner)
        }
        CasQrLogin.Response(response.code, if (call.confirm) response.casText() else "", expired)
    }

    /** Only reuse an existing site login. A network check cannot start authentication or follow a redirect. */
    internal suspend fun directoryOffCampus(mode: String, online: () -> Boolean?): Boolean? = inSession {
        lifetime.ensureActive()
        CampusNetworkCheck.forcedOnCampus(mode)?.let { return@inSession !it }
        if (online() == false) return@inSession null
        probeOnCampus { lock.withLock { (sites[LoginType.YWTB] as? YwtbLogin)?.idToken } }?.not()
    }

    private data class CampusVerdict(val onCampus: Boolean, val checkedAt: Long)
    private val lastVerdict = MutableStateFlow<CampusVerdict?>(null)

    // Display only. Never use a cached verdict to authorize or redirect a request.
    internal suspend fun displayOnCampus(mode: String, online: Boolean?, force: Boolean = false): Boolean? {
        lifetime.ensureActive()
        if (online == false) {
            lastVerdict.value = null
            return null
        }
        CampusNetworkCheck.forcedOnCampus(mode)?.let { return it }
        val last = lastVerdict.value
        if (!force && last != null && campusVerdictFresh(last.checkedAt, Clock.System.now().toEpochMilliseconds())) {
            return last.onCampus
        }
        return directoryOffCampus(mode) { online }?.not()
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

    internal suspend fun officialBrowserCookies(url: String): List<String> = inSession {
        client.officialBrowserCookies(url).also {
            currentCoroutineContext().ensureActive()
            lifetime.ensureActive()
        }
    }

    /** Snapshot school-whitelist cookies (direct client + initialized non-venue gateway jars). */
    internal suspend fun schoolWhitelistBrowserCookies(destination: String): List<com.xjtu.toolbox.account.BrowserCookieInstall> {
        val target = casUrlOrNull(destination)?.takeIf { it.isCasOrigin() } ?: return emptyList()
        val host = target.host.lowercase()
        val isGateway = host == WEBVPN_HOST
        val extra = if (isGateway) emptyList() else listOf(host)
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
                if (isGateway) {
                    val original = gatewayCodec?.fromVpnUrl(destination)
                    val preferredSite = original?.let { com.xjtu.toolbox.browser.BrowserDestination(it, "").site }
                    preferredSite?.takeIf { it != LoginType.VENUE }?.let { type ->
                        sites[type]?.client?.takeIf { it.isolatedOrigins?.throughVpn == true }
                            ?.let { collect(it.schoolWhitelistCookies(extra)) }
                    }
                    for ((type, lazyClient) in gateways) {
                        if (type != LoginType.VENUE && lazyClient.isInitialized()) {
                            collect(lazyClient.value.schoolWhitelistCookies(extra))
                        }
                    }
                }
                collect(client.schoolWhitelistCookies(extra))
                out.entries.mapNotNull { (key, line) ->
                    com.xjtu.toolbox.account.BrowserCookieInstall.forSchoolHost(key.first, line)
                }
            }
            currentCoroutineContext().ensureActive()
            lifetime.ensureActive()
            raw
        }
    }

    suspend fun officialServices(): String =
        readAuthenticated(LoginType.YWTB, true, YwtbToken::expired) { site ->
            val token = (site as YwtbLogin).idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
            CasRequest(
                OfficialServicesQuery.URL,
                OfficialServicesQuery.headers(YwtbToken.subject(token)) + (YwtbToken.HEADER to token),
                json = OfficialServicesQuery.BODY,
            )
        }.casText()

    suspend fun readSchoolInbox(endpoint: SchoolInboxEndpoint, interactive: Boolean): SchoolInboxResponse {
        val response = readAuthenticated(LoginType.YWTB, interactive, YwtbToken::expired) { site ->
            val token = (site as YwtbLogin).idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
            CasRequest(endpoint.url, mapOf(YwtbToken.HEADER to token))
        }
        return SchoolInboxResponse(response.code, response.casText())
    }

    suspend fun readScores(url: String, json: String?, interactive: Boolean): String {
        require(com.xjtu.toolbox.jwapp.JwappEndpoints.matches(url, json != null))
        return readAuthenticated(LoginType.JWAPP, interactive, JwappLogin::isAuthFailureBody) { site ->
            val token = (site as JwappLogin).authToken ?: throw AuthExpiredException()
            CasRequest(url, mapOf(JwappLogin.TOKEN_HEADER to token), json = json)
        }.casText()
    }

    suspend fun readCoupon(request: CasRequest, interactive: Boolean): String {
        require(request.url == CouponProtocol.LIST_URL || request.url == CouponProtocol.DETAIL_URL)
        require(request.json != null && request.headers == CouponProtocol.headers)
        return readAuthenticated(LoginType.COUPON, interactive, CouponLogin::isAuthFailureBody) { site ->
            val token = (site as CouponLogin).authToken ?: throw AuthExpiredException("加餐券")
            CasRequest(request.url, request.headers + ("Authorization" to token), json = request.json)
        }.casText()
    }

    suspend fun activateCoupon(request: CasRequest): String = inSession {
        require(request.url == CouponProtocol.ACTIVATE_URL)
        require(request.json != null && request.headers == CouponProtocol.headers)
        // The foreground gate and detail read establish the site session before submission.
        val site = lock.withLock { sites[LoginType.COUPON] as? CouponLogin }
            ?: throw AuthExpiredException(LoginType.COUPON.label)
        val token = site.authToken ?: throw AuthExpiredException(LoginType.COUPON.label)
        currentCoroutineContext().ensureActive()
        val response = exchangeAtSite(LoginType.COUPON, site,
            CasRequest(request.url, request.headers + (HttpHeaders.Authorization to token), json = request.json),
            followRedirects = false,
        )
        currentCoroutineContext().ensureActive()
        val text = response.casText()
        if ((site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true ||
            response.isCasLoginRedirect() || response.code in listOf(401, 403) ||
            (response.code in 200..299 && CouponProtocol.isActivationAuthFailure(text))) {
            invalidateSite(LoginType.COUPON, site)
            throw AuthExpiredException(LoginType.COUPON.label)
        }
        if (response.code !in 200..299) throw CampusHttpError(response.code)
        text
    }

    suspend fun readCouponImage(url: String): ByteArray? = inSession {
        val target = casUrlOrNull(url)?.takeIf { it.isCasOrigin() } ?: return@inSession null
        if (target.encodedPath == Url(CouponProtocol.ACTIVATE_URL).encodedPath) return@inSession null
        val login = lock.withLock { sites[LoginType.COUPON] }
        val transport = login?.client ?: if (!allSitesViaWebVpn) client else return@inSession null
        if (transport.isolatedOrigins is CampusLifeOrigins && !CampusLifeOrigins.acceptsCouponImage(target)) return@inSession null
        val response = transport.exchange(CasRequest(target.toString()), followRedirects = false)
        response.casBytes().takeIf { response.code in 200..299 }
    }

    suspend fun refreshScoreLogin() = inSession {
        lock.withLock { removeSite(LoginType.JWAPP) }
        ensure(LoginType.JWAPP, interactive = true)
        Unit
    }

    suspend fun transcriptUserId(): String = inSession {
        val login = ensure(LoginType.DZPZ, interactive = true) as DzpzLogin
        login.userId ?: throw AuthExpiredException(LoginType.DZPZ.label)
    }

    suspend fun requestTranscript(request: CasRequest): CasResponse = inSession {
        require(casAtSite(request.url, DzpzLogin.HOST) && request.json == null)
        requestSite(LoginType.DZPZ, request, interactive = true, sameOriginOnly = true)
    }

    internal suspend fun sportsRunEntry(): String = inSession {
        val site = ensure(LoginType.FITNESS, interactive = true) as KtorFitnessLogin
        SportsRunWeb.entry(site.tokens())
    }

    internal suspend fun sportsModule(module: SportsFitnessModule): String = inSession {
        val site = ensure(LoginType.FITNESS, interactive = true) as KtorFitnessLogin
        FitnessWire.buildModuleUrl(site.tokens(), module.url)
    }

    internal suspend fun sportsCall(path: String, fields: Map<String, Any>, legacy: Boolean, write: Boolean): JsonElement {
        require(FitnessEndpoint.isWrite(path) == write && (!write || !legacy))
        val (status, text) = fitnessCall(write) { sportsRequest(it.tokens(), path, fields, legacy) }
        if (status !in 200..299) {
            if (write) throw SportsWriteUncertainException(IOException("HTTP $status"))
            FitnessWire.checkNotServerError(status)
            throw CampusSportsFailure("学校体育服务响应 $status")
        }
        return try {
            decodeSportsResponse(text, requireAcknowledgement = write, keepEnvelope = path == FitnessEndpoint.GRADUATION.path)
        } catch (failure: CampusSportsFailure) {
            throw failure
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            if (write) throw SportsWriteUncertainException(failure)
            throw CampusSportsFailure("学校体育服务返回的数据无法解析")
        }
    }

    internal suspend fun fitnessScoreBody(
        path: String, fields: Map<String, String>, legacy: Boolean, interactive: Boolean = true,
    ): String {
        val (status, text) = fitnessCall(write = false, interactive = interactive) { it.scoreRequest(path, fields, legacy) }
        FitnessWire.checkNotServerError(status)
        if (status !in 200..299) throw CampusSportsFailure("学校体育服务响应 $status")
        return text
    }

    private suspend fun fitnessCall(
        write: Boolean, interactive: Boolean = true, request: (KtorFitnessLogin) -> CasRequest,
    ): Pair<Int, String> = inSession {
        for (attempt in 0..1) {
            val site = ensure(LoginType.FITNESS, interactive = interactive, fresh = attempt != 0) as KtorFitnessLogin
            val call = request(site)
            check(casAtSite(call.url, FitnessWire.TARGET_HOST) && call.form != null)
            val response = try {
                exchangeAtSite(LoginType.FITNESS, site, call, followRedirects = false)
            } catch (failure: IOException) {
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                if (write) throw SportsWriteUncertainException(failure)
                throw failure
            }
            lifetime.ensureActive()
            currentCoroutineContext().ensureActive()
            val text = response.casText()
            val redirect = if (response.code in 300..399) {
                response.casHeader(HttpHeaders.Location)?.let(response.casUrl::casResolve)
            } else null
            val expired = (site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true ||
                CasLoginPages.isAuthStatus(response.code) || redirect?.let(XJTULogin::isCasLoginUrl) == true ||
                (response.code < 500 && (FitnessWire.isLegacySessionLost(text) ||
                    sportsAuthFailure(text) || CasLoginPages.isAuthFailureResponse(text)))
            if (!expired) return@inSession response.code to text
            invalidateSite(LoginType.FITNESS, site)
            if (write || attempt != 0) throw AuthExpiredException("校园体育")
        }
        throw AuthExpiredException("校园体育")
    }

    internal suspend fun libraryRequest(call: LibraryRequest): LibraryResponse = inSession {
        require(client.reminder == null || call.mode == LibraryRequest.Mode.READ)
        val type = LoginType.LIBRARY
        val proxy = LibraryGateway(LIBRARY_GATEWAY, WEBVPN_HOST)
        val request = proxy.request(call)
        val mayRetry = call.mode == LibraryRequest.Mode.READ || call.mode == LibraryRequest.Mode.IMAGE
        val attempts = if (mayRetry) 2 else 1
        for (attempt in 0 until attempts) {
            val site = ensure(type, call.interactive)
            var next = request
            for (hop in 0..5) {
                val response = client.exchange(next, followRedirects = false)
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                val location = response.casHeader(HttpHeaders.Location)
                val redirect = if (response.code in 300..399 && location != null) {
                    proxy.resolve(response, location)
                } else null
                val expired = response.code == 401 || WebVpnUrl.isLoginLanding(response.casUrl) ||
                    (redirect != null && (WebVpnUrl.isLoginLanding(redirect) || XJTULogin.isCasLoginUrl(redirect))) ||
                    (call.mode != LibraryRequest.Mode.IMAGE &&
                        LibraryBookingQuery.isRedirectedToLogin(response.casText(), response.casUrl.toString()))
                if (expired) {
                    lock.withLock {
                        if (sites[type] === site) {
                            removeSite(type)
                            webVpnExpired = true
                        }
                    }
                    if (attempt + 1 == attempts) throw AuthExpiredException(type.label)
                    break
                }
                if (redirect != null && mayRetry && response.code in setOf(301, 302, 303, 307, 308)) {
                    val canonical = proxy.libraryUrl(redirect) ?: throw IOException("图书馆跳转地址无效")
                    // A GET redirect may only lead to another read of the same service.
                    next = proxy.request(call.copy(url = canonical))
                } else {
                    return@inSession proxy.response(response, redirect, call.mode)
                }
                if (hop == 5) throw IOException("图书馆跳转过多")
            }
        }
        throw AuthExpiredException(type.label)
    }

    internal suspend fun refreshLibraryLogin() = inSession {
        lock.withLock { removeSite(LoginType.LIBRARY); webVpnExpired = true }
        ensure(LoginType.LIBRARY, interactive = true)
        Unit
    }

    /** The LMS is the only remaining user of the raw JSON reader. Never infer a
     * different authenticated site from a supplied URL. Null is GET, "" is a zero-byte POST. */
    internal suspend fun requestLms(url: String, body: String?, interactive: Boolean): String = inSession {
        require(url.startsWith(LmsLogin.BASE_URL + "/") && casAtSite(url, LmsLogin.HOST))
        val request = CasRequest(url, LmsLogin.API_HEADERS, json = body)
        requestSite(LoginType.LMS, request, interactive).casText()
    }

    internal suspend fun lmsAttachment(
        raw: String, name: String, mime: String, anonymous: HttpClient,
    ): LmsAttachment = inSession {
        readLmsAttachment(raw, name, mime, readLms = { url ->
            requestSite(
                LoginType.LMS,
                CasRequest(url, mapOf("Referer" to LmsLogin.COURSES_URL, "Accept" to "*/*")),
                interactive = true,
                sameOriginOnly = true,
                lmsAttachment = true,
            )
        }, readMedia = { url -> anonymous.readLmsMedia(url) })
    }

    internal suspend fun saveLmsAttachment(
        raw: String, name: String, mime: String, anonymous: HttpClient, write: (ByteArray) -> Unit,
    ): LmsSavedAttachment = inSession {
        val body = LmsDownloadBody(name, mime, write)
        streamLmsAttachment(raw, body, readLms = { url ->
            requestSite(
                LoginType.LMS,
                CasRequest(url, mapOf("Referer" to LmsLogin.COURSES_URL, "Accept" to "*/*")),
                interactive = true, sameOriginOnly = true, lmsAttachment = true, lmsDownload = body,
            )
        }, anonymous = anonymous)
    }

    private val hello = MutableStateFlow<HelloProfile?>(null)
    val cachedHello = hello.asStateFlow()

    suspend fun helloProfile(): HelloProfile = inSession {
        withContext(Dispatchers.IO) {
            lock.withLock {
                hello.value?.takeIf { it.isFreshAt(Clock.System.now().toEpochMilliseconds()) }
                    ?.let { return@withLock it }
                val auth = HelloLogin(client, visitor, key)
                authenticate(auth, "hello", "个人信息系统", interactive = false)
                val response = client.exchange(CasRequest(HelloProfileQuery.url(HelloProfileQuery.HTTPS_BASE),
                    HelloProfileQuery.headers(HelloProfileQuery.HTTPS_BASE, auth.accessToken, auth.systemType)), followRedirects = false)
                if (response.code !in 200..299) throw AuthExpiredException()
                val profile = parseHelloProfile(response.casText(), "个人信息系统")
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
                if (profile.sno.isNotBlank() && profile.sno != account.accountId) throw AuthExpiredException()
                runCatching { com.xjtu.toolbox.hello.MajorHistoryStore.observe(account.accountId, hello.value, profile) }
                hello.value = profile
                profile
            }
        }
    }

    /** The URL comes from this session's authenticated profile response, not from a link or route argument. */
    suspend fun helloPortrait(expectedUrl: String): ByteArray? = inSession {
        if (expectedUrl.isBlank() || hello.value?.pictureUrl != expectedUrl) return@inSession null
        if (!casAtSite(expectedUrl, HelloLogin.BASE_HOST)) return@inSession null
        val response = client.exchange(CasRequest(expectedUrl), followRedirects = false)
        response.casBytes().takeIf { response.code == 200 && it.isNotEmpty() && hello.value?.pictureUrl == expectedUrl }
    }

    suspend fun studentInfo() = inSession {
        val site = ensure(LoginType.SS, interactive = false)
        val api = com.xjtu.toolbox.ss.SsProfileApi(com.xjtu.toolbox.auth.SsProfileSite(site.client))
        studentInfoDoc(api.load(com.xjtu.toolbox.ss.SsProfileApi.Part.entries))
    }

    /** Preserve the APK's original headers and unencoded fields, including empty POSTs. */
    suspend fun requestJwxt(request: CasRequest, interactive: Boolean): String = inSession {
        val prefix = JwxtSite.BASE + "/"
        require(request.url.startsWith(prefix) && request.json == null)
        for ((key, value) in request.headers) {
            require(key == "Accept" || key == "X-Requested-With" || (key == "Referer" && value.startsWith(prefix)))
            require(value.none { it.isISOControl() })
        }
        requestSite(LoginType.JWXT, request, interactive).casText()
    }

    internal suspend fun requestPayment(
        endpoint: PaymentEndpoint, json: String?, interactive: Boolean,
    ): String = inSession {
        require((endpoint == PaymentEndpoint.SELECTION) == (json != null))
        require(client.reminder == null)
        require(interactive || endpoint == PaymentEndpoint.CODE)
        requestSite(
            LoginType.CAMPUS_CARD, CasRequest(endpoint.url, endpoint.headers, json = json),
            interactive, sameOriginOnly = true, payment = endpoint,
        ).casText()
    }

    internal suspend fun markLmsRead(receipt: LmsMessageApi.Receipt): Int = inSession {
        require(client.reminder == null)
        val headers = LmsLogin.API_HEADERS
        val request = CasRequest("${LmsLogin.BASE_URL}/${receipt.path}", headers, form = emptyList())
        requestSite(LoginType.LMS, request, interactive = false, sameOriginOnly = true).code
    }

    internal suspend fun readCard(url: String, interactive: Boolean = true): CampusCardReply = inSession {
        require(url.startsWith(CampusCardLogin.BASE_URL + "/"))
        val type = LoginType.CAMPUS_CARD
        val body = requestSite(type, CasRequest(url), interactive = interactive, sameOriginOnly = true).casText()
        lock.withLock {
            val login = sites[type] as? CampusCardLogin ?: throw AuthExpiredException("校园卡")
            CampusCardReply(body, login.cardAccount.orEmpty(), login.userName.orEmpty(), login.studentNo.orEmpty())
        }
    }

    private suspend fun requestSite(
        type: LoginType,
        original: CasRequest,
        interactive: Boolean,
        retried: Boolean = false,
        sameOriginOnly: Boolean = false,
        payment: PaymentEndpoint? = null,
        lmsAttachment: Boolean = false,
        lmsDownload: LmsDownloadBody? = null,
    ): CasResponse {
        val target = Url(original.url)
        val site = ensure(type, interactive)
        val isGet = original.form == null && original.json == null
        val request = if (site is CampusCardLogin) {
            require(isGet || payment == PaymentEndpoint.SELECTION)
            val auth = site.makeAuthRequest(original.url).request
            if (payment == null) auth else {
                require(payment.url == original.url && sameOriginOnly)
                CasRequest(payment.url, auth.headers + payment.headers, json = original.json)
            }
        } else original
        lifetime.ensureActive()
        val response = exchangeAtSite(type, site,
            request, followRedirects = isGet || (!sameOriginOnly && site.client.isolatedOrigins == null),
            sameOriginOnly = sameOriginOnly,
            lmsDownload = lmsDownload,
        )
        currentCoroutineContext().ensureActive()
        lifetime.ensureActive()
        val text = if (sameOriginOnly) {
            val bytes = response.casBytes()
            bytes.decodeToString(endIndex = minOf(bytes.size, 8192))
        } else response.casText()
        val sameHost = response.casUrl.host.equals(target.host, ignoreCase = true)
        val gatewayLogin = WebVpnUrl.isLoginLanding(response.casUrl) ||
            (site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true
        val declinedRedirect = if (sameOriginOnly && response.code in 300..399) {
            response.casHeader(HttpHeaders.Location)?.let { location ->
                runCatching { URLBuilder(response.casUrl).takeFrom(location).build() }.getOrNull()
            }
        } else null
        val loginEntry = site is DzpzLogin && (
            DzpzLogin.isLoginEntry(response.casUrl) || declinedRedirect?.let(DzpzLogin::isLoginEntry) == true
        )
        if (gatewayLogin || XJTULogin.isCasLoginUrl(response.casUrl) ||
            declinedRedirect?.let(XJTULogin::isCasLoginUrl) == true || loginEntry ||
            (text.trimStart().startsWith('<') && CasLoginPages.isAuthFailureResponse(text)) ||
            (sameHost && (
                response.code == 401 || (site is DzpzLogin && response.code == 403) ||
                (type == LoginType.CAMPUS_CARD && isCampusCardAuthFailure(text))
            ))
        ) {
            lock.withLock {
                if (sites[type] === site) {
                    removeSite(type)
                }
            }
            // A non-null body is a POST, including the empty-body convention.
            if (isGet && !retried) {
                return requestSite(type, original, interactive, retried = true,
                    sameOriginOnly = sameOriginOnly, payment = payment, lmsAttachment = lmsAttachment, lmsDownload = lmsDownload)
            }
            throw AuthExpiredException(type.label)
        }
        if (!sameHost) throw IOException("校园请求跳转到非预期站点")
        if (lmsAttachment && lmsMediaLocation(response) != null) return response
        if (response.code !in 200..299) throw CampusHttpError(response.code)
        return response
    }

    private fun isCampusCardAuthFailure(text: String): Boolean {
        if (!text.trimStart().startsWith('{')) return false
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return false
        // The APK's card API checks the top-level business code exactly.
        return when (CampusCardContract.businessCode(root)) {
            "401" -> true
            "200" -> false
            else -> (root["message"] as? JsonPrimitive)?.contentOrNull
                ?.let(CampusCardContract::isAuthFailureBody) == true
        }
    }

    private enum class ProbeResult { VALID, INVALID, ERROR }

    companion object {
        private val WARMABLE_SITES = LoginType.entries.toSet()
        private const val WEBVPN_HOST = WebVpnUrl.INSTITUTION
        private const val WEBVPN_LOGIN_URL = WebVpnUrl.LOGIN_URL
        private const val LMS_H5_HOST = "lms-h5.xjtu.edu.cn"
        private val LMS_WEB_HOSTS = setOf(LmsLogin.HOST, LMS_H5_HOST)

        // HTTPS gateway for the university's HTTP-only library service.
        const val LIBRARY_GATEWAY = "https://$WEBVPN_HOST/http-8086/77726476706e69737468656265737421e2f00f902e322648741c9ce29d51367bae38"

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
