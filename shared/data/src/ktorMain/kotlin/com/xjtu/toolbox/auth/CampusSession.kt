package com.xjtu.toolbox.auth

import com.xjtu.toolbox.lms.LmsAttachment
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
import com.xjtu.toolbox.account.freshRsaPublicKey
import com.xjtu.toolbox.card.CampusCardContract
import com.xjtu.toolbox.card.CampusCardReply
import com.xjtu.toolbox.coupon.CouponProtocol
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.lms.LmsMessageApi
import com.xjtu.toolbox.ywtb.YwtbProfile
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.webvpn.WebVpnUrl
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

/** Campus services and the isolated textbook jars belong to one committed account. */
internal class CampusSession(
    val account: Account,
    private val mfa: MfaCoordinator,
    private val client: CasClient,
    private val textbookClientFactory: ((Boolean) -> CasClient)? = null,
    private val venueClientFactory: (() -> CasClient)? = null,
    private val classroomClientFactory: (() -> CasClient)? = null,
    private val textbookMode: () -> String = { SettingsStore().networkMode },
) {
    private val lock = Mutex()
    private val identityType = MutableStateFlow(account.accountType)

    fun applyIdentityType(type: AccountType) { identityType.value = type }

    suspend fun fetchProfile() = inSession {
        val auth = ensure(LoginType.YWTB, interactive = false) as YwtbLogin
        val token = auth.idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
        val response = client.exchange(CasRequest(
            YwtbProfile.URL, YwtbProfile.headers + ("x-id-token" to token),
        ), followRedirects = false)
        if (response.code in 300..399 || response.casUrl != Url(YwtbProfile.URL) || response.code == 401) {
            lock.withLock { if (sites[LoginType.YWTB] === auth) sites.remove(LoginType.YWTB) }
            throw AuthExpiredException()
        }
        YwtbProfile.parse(response.code, response.casText())
    }

    private val sites = mutableMapOf<LoginType, XJTULogin>()
    private val visitor = account.fpVisitorId ?: ByteArray(16) { secureRandomInt(256).toByte() }.toHex()
    private var key = account.freshRsaPublicKey(Clock.System.now().toEpochMilliseconds())
    private var webVpnExpired = false
    private val lifetime = Job()

    private class TextbookSession(val client: CasClient) {
        var login: JiaocaiLogin? = null
    }

    private val textbookSessions = mutableMapOf<Boolean, TextbookSession>()
    private var automaticTextbookVpn: Boolean? = null
    private var activeTextbookMode: String? = null

    private fun textbookSession(vpn: Boolean): TextbookSession = textbookSessions.getOrPut(vpn) {
        val isolated = checkNotNull(textbookClientFactory) { "教材会话未配置" }(vpn)
        check(isolated.isolatedOrigins?.throughVpn == vpn)
        lifetime.invokeOnCompletion { isolated.close() }
        TextbookSession(isolated)
    }

    fun close() {
        lifetime.cancel()
        hello.value = null
        client.close()
    }

    internal suspend fun <T> inSession(block: suspend () -> T): T = coroutineScope {
        // Keep the caller as parent and let closing the session cancel this operation as well.
        val operation = coroutineContext.job
        val registration = lifetime.invokeOnCompletion { operation.cancel() }
        try {
            operation.ensureActive()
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

    fun isSiteReady(type: LoginType): Boolean {
        if (!lock.tryLock()) return false
        return try {
            lifetime.isActive && if (type == LoginType.JIAOCAI) {
                val mode = textbookMode()
                val vpn = when (mode) {
                    SettingsStore.NETWORK_DIRECT -> false
                    SettingsStore.NETWORK_VPN -> true
                    else -> automaticTextbookVpn
                }
                mode == activeTextbookMode && vpn != null && textbookSessions[vpn]?.login != null
            } else {
                sites.containsKey(type)
            }
        } finally { lock.unlock() }
    }

    suspend fun loginSite(type: LoginType, interactive: Boolean = true) = inSession {
        if (type == LoginType.JIAOCAI) ensureTextbook(interactive) else ensure(type, interactive)
        Unit
    }

    private suspend fun authenticate(auth: XJTULogin, siteKey: String, siteLabel: String, interactive: Boolean) {
        auth.client.withCasCaller {
            auth.authenticateSite(account.accountId, account.password, siteKey, siteLabel,
                identityType.value.toXjtuLoginAccountType(), !interactive, mfa) {
                currentCoroutineContext().ensureActive()
                lifetime.ensureActive()
            }
        }
        currentCoroutineContext().ensureActive()
        key = auth.getRsaPublicKey() ?: key
    }

    private suspend fun ensure(type: LoginType, interactive: Boolean, fresh: Boolean = false) =
        withContext(Dispatchers.IO) {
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
                val auth = when (type) {
                    LoginType.VENUE -> {
                        ensureGateway(venueClient, interactive)
                        VenueLogin(venueClient, visitor, key, requireHttpsCredentials = true)
                    }
                    LoginType.SS -> SsLogin(client, visitor, key)
                    LoginType.JWXT -> JwxtLogin(client, visitor, key, allowExistingSession = !fresh)
                    LoginType.JWAPP -> JwappLogin(client, visitor, key)
                    LoginType.YWTB -> YwtbLogin(client, visitor, key)
                    LoginType.LMS -> LmsLogin(client, visitor, key)
                    LoginType.DZPZ -> DzpzLogin(client, visitor, key)
                    LoginType.CAMPUS_CARD -> CampusCardLogin(client, visitor)
                    LoginType.QMS -> LandingCasLogin(QmsProtocol.LOGIN_URL, QmsProtocol.HOST, client, visitor, key)
                    LoginType.ATTENDANCE -> AttendanceLogin(client, visitor, key, identityType.value.toXjtuLoginAccountType())
                    LoginType.ICLASSFACE -> com.xjtu.toolbox.iclassface.IclassfaceLogin(client, visitor, key)
                    LoginType.COUPON -> CouponLogin(client, visitor, key)
                    LoginType.FITNESS -> KtorFitnessLogin(client, visitor, key)
                    LoginType.LIBRARY -> LibraryLogin(client, visitor, key, LIBRARY_GATEWAY)
                    else -> throw IllegalArgumentException("不支持的认证类型")
                }
                authenticate(auth, type.name, type.label, interactive)
                sites[type] = auth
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

    internal suspend fun portalSchedule(interactive: Boolean) = inSession {
        ensure(LoginType.ATTENDANCE, interactive)
        com.xjtu.toolbox.attendance.KqPortalProtocol.currentSemester { request ->
            client.exchange(request, followRedirects = request.url == AttendanceLogin.LOGIN_URL)
        }
    }

    private val classroomClient by lazy {
        checkNotNull(classroomClientFactory).invoke().also { isolated ->
            check(isolated.isolatedOrigins is ClassroomOrigins)
            lifetime.invokeOnCompletion { isolated.close() }
        }
    }
    private var classroomGrant: JsGrant? = null

    internal suspend fun classroomSchedule(term: String, interactive: Boolean) = inSession {
        val grant = withContext(Dispatchers.IO) {
            lock.withLock {
                lifetime.ensureActive()
                classroomGrant?.takeIf {
                    JsLogin.validUntil(it.obtainedAtMs + it.timeoutSeconds * 1000L, Clock.System.now().toEpochMilliseconds())
                } ?: run {
                    ensureGateway(classroomClient, interactive)
                    val login = JsLogin(classroomClient, visitor, key)
                    authenticate(login, "js", "智慧教室平台", interactive)
                    checkNotNull(login.grantOrNull).also { classroomGrant = it }
                }
            }
        }
        com.xjtu.toolbox.schedule.JsScheduleCore { request ->
            check(request.url == JsLogin.SCHEDULE_URL && request.json != null)
            val headers = request.headers + mapOf(
                JsLogin.TOKEN_HEADER to grant.token, JsLogin.SYSTEM_HEADER to JsLogin.SYSTEM_VALUE,
            )
            val response = classroomClient.exchange(
                CasRequest(request.url, headers, json = request.json), followRedirects = false,
            )
            val body = response.text
            if (response.code in 300..399 || response.code == 401 || response.code == 403 ||
                JsLogin.expiredBody(body) || XJTULogin.isAuthFailureResponse(body)) {
                lock.withLock { if (classroomGrant === grant) classroomGrant = null }
                throw AuthExpiredException("智慧教室平台")
            }
            response.code to body
        }.getSchedule(term)
    }

    private val venueClient by lazy {
        checkNotNull(venueClientFactory).invoke().also { isolated ->
            check(isolated.isolatedOrigins is VenueOrigins)
            lifetime.invokeOnCompletion { isolated.close() }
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
            lock.withLock { if (sites[LoginType.VENUE] === auth) sites.remove(LoginType.VENUE) }
            if (request.form != null || attempt != 0) throw AuthExpiredException("体育场馆")
        }
        throw AuthExpiredException("体育场馆")
    }

    private suspend fun ensureTextbook(
        interactive: Boolean,
        legacy: Boolean = false,
    ): Pair<CasClient, JiaocaiLogin> = withContext(Dispatchers.IO) {
        lock.withLock {
            lifetime.ensureActive()
            val mode = textbookMode()
            if (mode != activeTextbookMode) {
                automaticTextbookVpn = null
                activeTextbookMode = mode
            }
            val vpn = when {
                legacy || mode == SettingsStore.NETWORK_VPN -> true
                mode == SettingsStore.NETWORK_DIRECT -> false
                else -> automaticTextbookVpn ?: textbookNeedsVpn().also { automaticTextbookVpn = it }
            }
            val session = textbookSession(vpn)
            session.login?.let { return@withLock session.client to it }
            if (vpn) ensureGateway(session.client, interactive)
            val login = JiaocaiLogin(session.client, visitor, key, requireHttpsCredentials = true)
            authenticate(login, LoginType.JIAOCAI.name, LoginType.JIAOCAI.label, interactive)
            session.login = login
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
                ) lock.withLock { automaticTextbookVpn = null }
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
                textbookSessions.values.firstOrNull { it.client === isolated && it.login === login }?.login = null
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
            val response = client.exchange(request(site), followRedirects = false)
            currentCoroutineContext().ensureActive()
            val text = response.casText()
            // Never follow authenticated redirects. Only a known CAS landing justifies renewal.
            if (response.isCasLoginRedirect() || response.code == 401 || response.code == 403 ||
                (response.code in 200..299 && (expired(text) || (text.trimStart().startsWith('<') &&
                    CasLoginPages.isAuthFailureResponse(text))))) {
                lock.withLock { if (sites[type] === site) sites.remove(type) }
            } else {
                if (response.code !in 200..299) throw CampusHttpError(response.code)
                return@inSession response
            }
        }
        throw AuthExpiredException(type.label)
    }

    private fun CasResponse.isCasLoginRedirect(): Boolean {
        if (code !in setOf(301, 302, 303, 307, 308)) return false
        val dest = casHeader(HttpHeaders.Location)?.let(::casUrlOrNull) ?: return false
        return dest.isCasOrigin() && XJTULogin.isCasLoginUrl(dest)
    }

    internal suspend fun qms(query: QmsRequest, interactive: Boolean): Pair<Int, String> =
        sessionApi(LoginType.QMS, interactive, query.method == "GET",
            CasRequest(query.url, query.headers, json = query.json), HttpMethod.parse(query.method))

    internal suspend fun activityCall(query: SsActivityRequest): Pair<Int, String> =
        sessionApi(LoginType.SS, true, query.readOnly,
            CasRequest(query.url, query.headers, form = listOf("data" to query.data)), HttpMethod.Post)

    internal suspend fun activityCover(url: String, referer: String): ByteArray? = inSession {
        if (!casAtSite(url, SsLogin.HOST) || referer != SsLogin.APP_INDEX) return@inSession null
        ensure(LoginType.SS, interactive = false)
        val response = client.exchange(CasRequest(url, mapOf("Referer" to referer)), followRedirects = false)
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
            val response = if (method == HttpMethod.Get) {
                client.exchange(request, followRedirects = false)
            } else {
                client.exchange(request, followRedirects = false, bodyMethod = method)
            }
            currentCoroutineContext().ensureActive()
            val text = response.casText()
            if (response.isCasLoginRedirect() || response.code == 401 || response.code == 403 ||
                (response.code in 200..299 && (response.casHeader(HttpHeaders.ContentType)
                    ?.contains("text/html", ignoreCase = true) == true || text.trimStart().startsWith('<')))) {
                lock.withLock { if (sites[type] === site) sites.remove(type) }
            } else {
                if (response.code in 300..399) throw CampusHttpError(response.code)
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

    private val qrSso = Mutex()
    private var qrMark: Pair<YwtbLogin, Long>? = null

    /** 首次进入和确认时都核对当前会话。扫码、预确认和授权均不重放、不跟跳转。 */
    internal suspend fun qrCall(call: CasQrLogin.Request): CasQrLogin.Response = inSession {
        val type = LoginType.YWTB
        val owner = qrSso.withLock {
            var site = ensure(type, interactive = true) as YwtbLogin
            val mark = qrMark
            if (mark?.first !== site || !YwtbLogin.webSsoFresh(mark.second, elapsedRealtimeMs())) {
                val probe = try {
                    client.exchange(CasRequest(YwtbLogin.YWTB_LOGIN_URL))
                } catch (_: IOException) {
                    null
                }
                if (probe != null) {
                    if (!YwtbLogin.webSsoAlive(probe.casUrl)) {
                        lock.withLock { if (sites[type] === site) sites.remove(type) }
                        site = ensure(type, interactive = true) as YwtbLogin
                    }
                    qrMark = site to elapsedRealtimeMs()
                }
            }
            site
        }
        val token = owner.idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
        currentCoroutineContext().ensureActive()
        val response = client.exchange(
            CasRequest(call.url, call.headers + ("x-id-token" to token),
                form = if (call.confirm) emptyList() else null),
            followRedirects = false,
        )
        val expired = response.code == 401 || response.isCasLoginRedirect()
        if (expired) {
            lock.withLock { if (sites[type] === owner) sites.remove(type) }
        }
        CasQrLogin.Response(response.code, if (call.confirm) response.casText() else "", expired)
    }

    /** Only reuse an existing site login. A network check cannot start authentication or follow a redirect. */
    internal suspend fun directoryOffCampus(mode: String, online: () -> Boolean?): Boolean? = inSession {
        lifetime.ensureActive()
        CampusNetworkCheck.forcedOnCampus(mode)?.let { return@inSession !it }
        if (online() == false) return@inSession null
        try {
            withTimeoutOrNull(CampusNetworkCheck.TIMEOUT_MS) {
                val token = lock.withLock { (sites[LoginType.YWTB] as? YwtbLogin)?.idToken }
                val headers = if (token.isNullOrBlank()) emptyMap() else mapOf("x-id-token" to token)
                val response = client.exchange(CasRequest(CampusNetworkCheck.URL, headers), followRedirects = false)
                if (response.code != 200 || response.casUrl != Url(CampusNetworkCheck.URL)) return@withTimeoutOrNull null
                CampusNetworkCheck.onCampus(response.casText())?.not()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    suspend fun officialServices(): String =
        readAuthenticated(LoginType.YWTB, true, YwtbToken::expired) { site ->
            val token = (site as YwtbLogin).idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
            CasRequest(
                OfficialServicesQuery.URL,
                OfficialServicesQuery.headers(YwtbToken.subject(token)) + ("x-id-token" to token),
                json = OfficialServicesQuery.BODY,
            )
        }.casText()

    suspend fun readSchoolInbox(endpoint: SchoolInboxEndpoint, interactive: Boolean): SchoolInboxResponse {
        val response = readAuthenticated(LoginType.YWTB, interactive, YwtbToken::expired) { site ->
            val token = (site as YwtbLogin).idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
            CasRequest(endpoint.url, mapOf("x-id-token" to token))
        }
        return SchoolInboxResponse(response.code, response.casText())
    }

    suspend fun readScores(url: String, json: String, interactive: Boolean): String {
        require(url == "https://jwapp.xjtu.edu.cn/api/biz/v410/score/termScore" ||
            url == "https://jwapp.xjtu.edu.cn/api/biz/v410/score/scoreDetail")
        return readAuthenticated(LoginType.JWAPP, interactive, JwappLogin::isAuthFailureBody) { site ->
            val token = (site as JwappLogin).authToken ?: throw AuthExpiredException()
            CasRequest(url, mapOf("Authorization" to token), json = json)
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
        val response = client.exchange(
            CasRequest(request.url, request.headers + (HttpHeaders.Authorization to token), json = request.json),
            followRedirects = false,
        )
        currentCoroutineContext().ensureActive()
        val text = response.casText()
        if (response.isCasLoginRedirect() || response.code in listOf(401, 403) ||
            (response.code in 200..299 && CouponProtocol.isActivationAuthFailure(text))) {
            lock.withLock { if (sites[LoginType.COUPON] === site) sites.remove(LoginType.COUPON) }
            throw AuthExpiredException(LoginType.COUPON.label)
        }
        if (response.code !in 200..299) throw CampusHttpError(response.code)
        text
    }

    suspend fun readCouponImage(url: String): ByteArray? = inSession {
        val target = casUrlOrNull(url)?.takeIf { it.isCasOrigin() } ?: return@inSession null
        if (target.encodedPath == Url(CouponProtocol.ACTIVATE_URL).encodedPath) return@inSession null
        val response = client.exchange(CasRequest(target.toString()), followRedirects = false)
        response.casBytes().takeIf { response.code in 200..299 }
    }

    suspend fun refreshScoreLogin() = inSession {
        lock.withLock { sites.remove(LoginType.JWAPP) }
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

    internal suspend fun sportsModule(module: SportsFitnessModule): String = inSession {
        val site = ensure(LoginType.FITNESS, interactive = true) as KtorFitnessLogin
        FitnessWire.buildModuleUrl(site.tokens(), module.url)
    }

    internal suspend fun sportsCall(path: String, fields: Map<String, Any>, legacy: Boolean, write: Boolean): JsonElement {
        val changes = setOf("WpCourse/taskCourse", "WpCourse/addFavorite")
        require((path in changes) == write && (!write || !legacy))
        val (status, text) = fitnessCall(write) { sportsRequest(it.tokens(), path, fields, legacy) }
        if (status !in 200..299) {
            if (write) throw SportsWriteUncertainException(IOException("HTTP $status"))
            FitnessWire.checkNotServerError(status)
            throw CampusSportsFailure("学校体育服务响应 $status")
        }
        return try {
            decodeSportsResponse(text, requireAcknowledgement = write, keepEnvelope = path == "fitness/getGraduationScore")
        } catch (failure: CampusSportsFailure) {
            throw failure
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            if (write) throw SportsWriteUncertainException(failure)
            throw CampusSportsFailure("学校体育服务返回的数据无法解析")
        }
    }

    internal suspend fun fitnessScoreBody(path: String, fields: Map<String, String>, legacy: Boolean): String {
        val (status, text) = fitnessCall(write = false) { it.scoreRequest(path, fields, legacy) }
        FitnessWire.checkNotServerError(status)
        if (status !in 200..299) throw CampusSportsFailure("学校体育服务响应 $status")
        return text
    }

    private suspend fun fitnessCall(write: Boolean, request: (KtorFitnessLogin) -> CasRequest): Pair<Int, String> = inSession {
        for (attempt in 0..1) {
            val site = ensure(LoginType.FITNESS, interactive = true, fresh = attempt != 0) as KtorFitnessLogin
            val call = request(site)
            check(casAtSite(call.url, FitnessWire.TARGET_HOST) && call.form != null)
            val response = try {
                client.exchange(call, followRedirects = false)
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
            val expired = response.code == 401 || redirect?.let(XJTULogin::isCasLoginUrl) == true ||
                (response.code < 500 && (sportsAuthFailure(text) || CasLoginPages.isAuthFailureResponse(text)))
            if (!expired) return@inSession response.code to text
            lock.withLock { if (sites[LoginType.FITNESS] === site) sites.remove(LoginType.FITNESS) }
            if (write || attempt != 0) throw AuthExpiredException("校园体育")
        }
        throw AuthExpiredException("校园体育")
    }

    internal suspend fun libraryRequest(call: LibraryRequest): LibraryResponse = inSession {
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
                            sites.remove(type)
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
        lock.withLock { sites.remove(LoginType.LIBRARY); webVpnExpired = true }
        ensure(LoginType.LIBRARY, interactive = true)
        Unit
    }

    suspend fun request(url: String, body: String?, interactive: Boolean): String = inSession {
        val type = when {
            url.startsWith(LIBRARY_GATEWAY + "/") -> LoginType.LIBRARY
            url.startsWith(LmsLogin.BASE_URL + "/") -> LoginType.LMS
            url.startsWith(CampusCardLogin.BASE_URL + "/") -> LoginType.CAMPUS_CARD
            url.startsWith(XJTULogin.JWXT_URL.substringBefore("/jwapp/") + "/jwapp/") -> LoginType.JWXT
            else -> throw IOException("校园请求地址无效")
        }
        val headers = mutableMapOf("X-Requested-With" to "XMLHttpRequest")
        if (type == LoginType.LMS) headers["Referer"] = LmsLogin.BASE_URL + "/user/courses"
        val request = CasRequest(url, headers,
            form = body?.takeUnless { type == LoginType.LMS }?.let { raw ->
                // Decode form spaces before query parsing. Encoded literal plus signs stay intact.
                parseQueryString(raw.replace("+", "%20")).entries().flatMap { (k, values) -> values.map { k to it } }
            },
            json = body?.takeIf { type == LoginType.LMS }?.ifEmpty { "{}" },
        )
        requestSite(type, request, interactive).casText()
    }

    internal suspend fun lmsAttachment(
        raw: String, name: String, mime: String, anonymous: HttpClient,
    ): LmsAttachment = inSession {
        readLmsAttachment(raw, name, mime, readLms = { url ->
            requestSite(
                LoginType.LMS,
                CasRequest(url, mapOf("Referer" to "${LmsLogin.BASE_URL}/user/courses", "Accept" to "*/*")),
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
                CasRequest(url, mapOf("Referer" to "${LmsLogin.BASE_URL}/user/courses", "Accept" to "*/*")),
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
        ensure(LoginType.SS, interactive = false)
        val api = com.xjtu.toolbox.ss.SsProfileApi(client)
        studentInfoDoc(api.load(com.xjtu.toolbox.ss.SsProfileApi.Part.entries))
    }

    /** Preserve the APK's original headers and unencoded fields, including empty POSTs. */
    suspend fun requestJwxt(request: CasRequest, interactive: Boolean): String = inSession {
        val prefix = XJTULogin.JWXT_URL.substringBefore("/jwapp/") + "/jwapp/"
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
        require(interactive || endpoint == PaymentEndpoint.CODE)
        requestSite(
            LoginType.CAMPUS_CARD, CasRequest(endpoint.url, endpoint.headers, json = json),
            interactive, sameOriginOnly = true, payment = endpoint,
        ).casText()
    }

    internal suspend fun markLmsRead(receipt: LmsMessageApi.Receipt): Int = inSession {
        val headers = mapOf("Referer" to "${LmsLogin.BASE_URL}/user/courses", "Accept" to "application/json, text/plain, */*")
        val request = CasRequest("${LmsLogin.BASE_URL}/${receipt.path}", headers, form = emptyList())
        requestSite(LoginType.LMS, request, interactive = false, sameOriginOnly = true).code
    }

    internal suspend fun readCard(url: String): CampusCardReply = inSession {
        require(url.startsWith(CampusCardLogin.BASE_URL + "/"))
        val type = LoginType.CAMPUS_CARD
        val body = requestSite(type, CasRequest(url), interactive = true, sameOriginOnly = true).casText()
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
        val response = client.exchange(
            request, followRedirects = !sameOriginOnly || isGet, sameOriginOnly = sameOriginOnly,
            lmsDownload = lmsDownload,
        )
        currentCoroutineContext().ensureActive()
        lifetime.ensureActive()
        val text = if (sameOriginOnly) {
            val bytes = response.casBytes()
            bytes.decodeToString(endIndex = minOf(bytes.size, 8192))
        } else response.casText()
        val sameHost = response.casUrl.host.equals(target.host, ignoreCase = true)
        val gatewayLogin = WebVpnUrl.isLoginLanding(response.casUrl)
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
                    sites.remove(type)
                    if (type == LoginType.LIBRARY && gatewayLogin) webVpnExpired = true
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

    companion object {
        private const val WEBVPN_HOST = WebVpnUrl.INSTITUTION
        private const val WEBVPN_LOGIN_URL = WebVpnUrl.LOGIN_URL

        // HTTPS gateway for the university's HTTP-only library service.
        const val LIBRARY_GATEWAY = "https://$WEBVPN_HOST/http-8086/77726476706e69737468656265737421e2f00f902e322648741c9ce29d51367bae38"

        private fun needsWebVpnLogin(url: Url): Boolean =
            WebVpnUrl.isLoginLanding(url) || XJTULogin.casPath(url) != null
    }
}
