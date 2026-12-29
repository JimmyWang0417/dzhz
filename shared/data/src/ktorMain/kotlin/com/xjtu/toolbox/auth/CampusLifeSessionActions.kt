// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.AccountVerification
import com.xjtu.toolbox.card.CampusCardReply
import com.xjtu.toolbox.coupon.CouponProtocol
import com.xjtu.toolbox.fitness.CampusSportsFailure
import com.xjtu.toolbox.fitness.FitnessEndpoint
import com.xjtu.toolbox.fitness.FitnessWire
import com.xjtu.toolbox.fitness.SportsFitnessModule
import com.xjtu.toolbox.fitness.SportsRunWeb
import com.xjtu.toolbox.fitness.SportsWriteUncertainException
import com.xjtu.toolbox.fitness.decodeSportsResponse
import com.xjtu.toolbox.fitness.sportsAuthFailure
import com.xjtu.toolbox.fitness.sportsRequest
import com.xjtu.toolbox.hello.HelloLogin
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.hello.HelloProfileQuery
import com.xjtu.toolbox.hello.MajorHistoryStore
import com.xjtu.toolbox.hello.parseHelloProfile
import com.xjtu.toolbox.home.EnrollmentCertificate
import com.xjtu.toolbox.inbox.SchoolInboxEndpoint
import com.xjtu.toolbox.inbox.SchoolInboxResponse
import com.xjtu.toolbox.library.LibraryBookingQuery
import com.xjtu.toolbox.library.LibraryRequest
import com.xjtu.toolbox.library.LibraryResponse
import com.xjtu.toolbox.pay.PaymentEndpoint
import com.xjtu.toolbox.profile.studentInfoDoc
import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivityRequest
import com.xjtu.toolbox.ss.KtorSsProfileSite
import com.xjtu.toolbox.ss.SsProfileApi
import com.xjtu.toolbox.ywtb.UserInfo
import com.xjtu.toolbox.ywtb.YwtbProfile
import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonElement
import kotlin.time.Clock

/** 仅在统一认证扫码授权页与确认页之间执行一次用户主动请求，禁止在后台守卫模式下调用。 */
internal suspend fun CampusSession.qrCall(call: CasQrLogin.Request): CasQrLogin.Response = inSession {
    require(!accessGuardActive() && CasQrLogin.acceptsRequest(call.url, call.confirm))
    val type = LoginType.YWTB
    val owner = ensureWebSso(forBrowser = false)
    val token = owner.idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
    val response = exchangeAtSite(
        type,
        owner,
        CasRequest(call.url, call.headers + (YwtbToken.HEADER to token), form = if (call.confirm) emptyList() else null),
        followRedirects = false,
    )
    currentCoroutineContext().ensureActive()
    lifetime.ensureActive()
    val expired = response.code == 401 || response.casLoginRedirect() ||
        (owner.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true
    if (expired) {
        invalidateSite(type, owner)
    }
    CasQrLogin.Response(response.code, if (call.confirm) response.casText() else "", expired)
}

/** 仅向场馆预订网关的初始 OAuth 跳板暴露现有会话票据。 */
internal suspend fun CampusSession.venueBrowserCookies(url: String): List<String> = inSession {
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

/** 执行一次场馆业务请求；仅在确认会话失效且为可重放只读请求时重登重试一次。 */
internal suspend fun CampusSession.venueRequest(request: CasRequest): CasResponse = inSession {
    VenueOrigins.checkBusinessRequest(request)
    repeat(2) { attempt ->
        val auth = ensure(LoginType.VENUE, interactive = true)
        val response = auth.client.exchange(request, followRedirects = false)
        if (!(auth.client.isolatedOrigins as VenueOrigins).expired(response)) {
            if (response.code in 300..399) throw CasOriginRejected()
            return@inSession response
        }
        invalidateSite(LoginType.VENUE, auth)
        if (attempt != 0 || !VenueEndpoint.canReplay(request)) throw AuthExpiredException(LoginType.VENUE.label)
    }
    throw AuthExpiredException(LoginType.VENUE.label)
}

/** 执行一次学工活动接口调用。 */
internal suspend fun CampusSession.activityCall(query: SsActivityRequest, interactive: Boolean = true): Pair<Int, String> =
    sessionApi(LoginType.SS, interactive, query.readOnly, query.request, HttpMethod.Post)

/** 仅允许团体活动报名页获取当前学工网关票据。 */
internal suspend fun CampusSession.activityBrowserCookies(url: String): List<String> = inSession {
    lock.withLock {
        val login = sites[LoginType.SS] as? SsLogin ?: return@withLock emptyList()
        val policy = login.client.isolatedOrigins as? SsOrigins ?: return@withLock emptyList()
        val index = policy.wire(Url(SsActivityApi.ACTIVITY_INDEX)) ?: return@withLock emptyList()
        val rawId = url.substringAfter(index.toString() + SsActivityApi.DETAIL_FRAGMENT, "")
        val id = decodeUrlComponentOrNull(rawId) ?: return@withLock emptyList()
        if (id.isBlank() || gatewayCodec?.toVpnUrl(SsActivityApi.detailWebUrl(id)) != url) {
            return@withLock emptyList()
        }
        val ticket = login.client.officialBrowserCookies(index.toString()).singleOrNull()
        lifetime.ensureActive()
        listOfNotNull(ticket)
    }
}

/** 读取学工活动封面图字节。 */
internal suspend fun CampusSession.activityCover(url: String, referer: String): ByteArray? = inSession {
    val target = casUrlOrNull(url) ?: return@inSession null
    if (!casAtSite(url, SsLogin.HOST) || referer != SsLogin.APP_INDEX) return@inSession null
    if (!SsOrigins.acceptsCover(target)) return@inSession null
    val site = ensure(LoginType.SS, interactive = false)
    val response = exchangeAtSite(
        LoginType.SS,
        site,
        CasRequest(url, mapOf(HttpHeaders.Referrer to referer)),
        followRedirects = false,
    )
    currentCoroutineContext().ensureActive()
    lifetime.ensureActive()
    response.casBytes().takeIf {
        response.code == 200 &&
            response.casHeader(HttpHeaders.ContentType)?.startsWith("image/", ignoreCase = true) == true
    }
}

/** 读取一网通办校内待办或消息列表。 */
internal suspend fun CampusSession.readSchoolInbox(
    endpoint: SchoolInboxEndpoint,
    interactive: Boolean,
): SchoolInboxResponse {
    val response = readAuthenticated(LoginType.YWTB, interactive, YwtbToken::expired) { site ->
        val token = (site as YwtbLogin).idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
        CasRequest(endpoint.url, mapOf(YwtbToken.HEADER to token))
    }
    return SchoolInboxResponse(response.code, response.casText())
}

/** 读取餐券系统只读接口。 */
internal suspend fun CampusSession.readCoupon(request: CasRequest, interactive: Boolean): String {
    require(request.url == CouponProtocol.LIST_URL || request.url == CouponProtocol.DETAIL_URL)
    require(request.json != null && request.headers == CouponProtocol.headers)
    return readAuthenticated(LoginType.COUPON, interactive, CouponLogin::isAuthFailureBody) { site ->
        val token = (site as CouponLogin).authToken ?: throw AuthExpiredException("加餐券")
        CasRequest(request.url, request.headers + (HttpHeaders.Authorization to token), json = request.json)
    }.casText()
}

/** 激活餐券（写操作，失败或过期时绝不自动重发）。 */
internal suspend fun CampusSession.activateCoupon(request: CasRequest): String = inSession {
    require(request.url == CouponProtocol.ACTIVATE_URL)
    require(request.json != null && request.headers == CouponProtocol.headers && !accessGuardActive())
    val site = lock.withLock { sites[LoginType.COUPON] as? CouponLogin }
        ?: throw AuthExpiredException(LoginType.COUPON.label)
    val token = site.authToken ?: throw AuthExpiredException(LoginType.COUPON.label)
    currentCoroutineContext().ensureActive()
    val response = exchangeAtSite(
        LoginType.COUPON,
        site,
        CasRequest(request.url, request.headers + (HttpHeaders.Authorization to token), json = request.json),
        followRedirects = false,
    )
    currentCoroutineContext().ensureActive()
    val text = response.casText()
    if ((site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true ||
        response.casLoginRedirect() || response.code in listOf(401, 403) ||
        (response.code in 200..299 && CouponProtocol.isActivationAuthFailure(text))
    ) {
        invalidateSite(LoginType.COUPON, site)
        throw AuthExpiredException(LoginType.COUPON.label)
    }
    if (response.code !in 200..299) throw CampusHttpError(response.code)
    text
}

/** 读取餐券图片资源。 */
internal suspend fun CampusSession.readCouponImage(url: String): ByteArray? = inSession {
    val target = casUrlOrNull(url)?.takeIf { it.isCasOrigin() } ?: return@inSession null
    if (target.encodedPath == Url(CouponProtocol.ACTIVATE_URL).encodedPath) return@inSession null
    val login = lock.withLock { sites[LoginType.COUPON] }
    val transport = login?.client ?: if (!allSitesViaWebVpn) client else return@inSession null
    if (transport.isolatedOrigins is CampusLifeOrigins && !CampusLifeOrigins.acceptsCouponImage(target)) {
        return@inSession null
    }
    val response = transport.exchange(CasRequest(target.toString()), followRedirects = false)
    currentCoroutineContext().ensureActive()
    lifetime.ensureActive()
    response.casBytes().takeIf { response.code in 200..299 }
}

/** 获取体育阳光跑启动页地址。 */
internal suspend fun CampusSession.sportsRunEntry(): String = inSession {
    val site = ensure(LoginType.FITNESS, interactive = true) as KtorFitnessLogin
    SportsRunWeb.entry(site.tokens())
}

/** 获取指定体育/体测 H5 模块启动地址。 */
internal suspend fun CampusSession.sportsModule(module: SportsFitnessModule): String = inSession {
    val site = ensure(LoginType.FITNESS, interactive = true) as KtorFitnessLogin
    FitnessWire.buildModuleUrl(site.tokens(), module.url)
}

/** 调用体育或乐跑接口。 */
internal suspend fun CampusSession.sportsCall(
    path: String,
    fields: Map<String, Any>,
    legacy: Boolean,
    write: Boolean,
): JsonElement {
    require(FitnessEndpoint.isWrite(path) == write && (!write || !legacy))
    val (status, text) = fitnessCall(write) { sportsRequest(it.tokens(), path, fields, legacy) }
    if (status !in 200..299) {
        if (write) throw SportsWriteUncertainException(IOException("HTTP $status"))
        FitnessWire.checkNotServerError(status)
        throw CampusSportsFailure("学校体育服务响应 $status")
    }
    return decodeSportsPayload(path, text, write)
}

private fun decodeSportsPayload(path: String, text: String, write: Boolean): JsonElement = try {
    decodeSportsResponse(
        text,
        requireAcknowledgement = write,
        keepEnvelope = path == FitnessEndpoint.GRADUATION.path,
    )
} catch (failure: CampusSportsFailure) {
    throw failure
} catch (failure: Exception) {
    if (failure is CancellationException) throw failure
    if (write) throw SportsWriteUncertainException(failure)
    throw CampusSportsFailure("学校体育服务返回的数据无法解析")
}

/** 调用体测成绩或通知接口。 */
internal suspend fun CampusSession.fitnessScoreBody(
    path: String,
    fields: Map<String, String>,
    legacy: Boolean,
    interactive: Boolean = true,
): String {
    val (status, text) = fitnessCall(write = false, interactive = interactive) {
        it.scoreRequest(path, fields, legacy)
    }
    FitnessWire.checkNotServerError(status)
    if (status !in 200..299) throw CampusSportsFailure("学校体育服务响应 $status")
    return text
}

private suspend fun CampusSession.fitnessCall(
    write: Boolean,
    interactive: Boolean = true,
    request: (KtorFitnessLogin) -> CasRequest,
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
        if (!isFitnessExpired(site, response, text)) return@inSession response.code to text
        invalidateSite(LoginType.FITNESS, site)
        if (write || attempt != 0) throw AuthExpiredException("校园体育")
    }
    throw AuthExpiredException("校园体育")
}

private fun isFitnessExpired(site: KtorFitnessLogin, response: CasResponse, text: String): Boolean {
    val redirect = if (response.code in 300..399) {
        response.casHeader(HttpHeaders.Location)?.let(response.casUrl::casResolve)
    } else null
    return (site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true ||
        CasLoginPages.isAuthStatus(response.code) ||
        redirect?.let(XJTULogin::isCasLoginUrl) == true ||
        (response.code < 500 && (
            FitnessWire.isLegacySessionLost(text) ||
                sportsAuthFailure(text) ||
                CasLoginPages.isAuthFailureResponse(text)
            ))
}

/** 经 WebVPN 网关发送图书馆座位请求。 */
internal suspend fun CampusSession.libraryRequest(call: LibraryRequest): LibraryResponse = inSession {
    require(!accessGuardActive() || call.mode == LibraryRequest.Mode.READ)
    val type = LoginType.LIBRARY
    val proxy = LibraryGateway(CampusSession.LIBRARY_GATEWAY, CampusSession.WEBVPN_HOST)
    val wireRequest = proxy.request(call)
    val logicalRequest = CasRequest(call.url, call.headers, form = call.form)
    val mayRetry = call.mode == LibraryRequest.Mode.READ || call.mode == LibraryRequest.Mode.IMAGE
    val attempts = if (mayRetry) 2 else 1
    repeat(attempts) { attempt ->
        val site = ensure(type, call.interactive)
        val useOrigins = site.client.isolatedOrigins != null
        val initial = if (useOrigins) logicalRequest else wireRequest
        val reply = followLibraryRequest(site.client, useOrigins, proxy, call, initial, mayRetry)
        if (reply != null) return@inSession reply
        lock.withLock {
            if (sites[type] === site) {
                removeSite(type)
                webVpnExpired = true
            }
        }
        if (attempt + 1 == attempts) throw AuthExpiredException(type.label)
    }
    throw AuthExpiredException(type.label)
}

private suspend fun CampusSession.followLibraryRequest(
    transport: CasClient,
    useOrigins: Boolean,
    proxy: LibraryGateway,
    call: LibraryRequest,
    initial: CasRequest,
    mayRetry: Boolean,
): LibraryResponse? {
    var next = initial
    for (hop in 0..5) {
        val response = transport.exchange(next, followRedirects = false)
        currentCoroutineContext().ensureActive()
        lifetime.ensureActive()
        val location = response.casHeader(HttpHeaders.Location)
        val redirect = if (response.code in 300..399 && location != null) {
            if (useOrigins) response.casUrl.casResolve(location) else proxy.resolve(response, location)
        } else null
        if (isLibraryExpired(call, response, redirect)) return null
        if (redirect != null && mayRetry && response.code in setOf(301, 302, 303, 307, 308)) {
            val canonical = proxy.libraryUrl(redirect) ?: throw IOException("图书馆跳转地址无效")
            val nextCall = call.copy(url = canonical)
            // GET 重定向只允许继续读取同一图书馆服务。
            val validated = proxy.request(nextCall)
            next = if (useOrigins) CasRequest(nextCall.url, nextCall.headers, form = nextCall.form) else validated
        } else {
            return proxy.response(response, redirect, call.mode)
        }
        if (hop == 5) throw IOException("图书馆跳转过多")
    }
    throw IOException("图书馆跳转过多")
}

private fun isLibraryExpired(call: LibraryRequest, response: CasResponse, redirect: Url?): Boolean {
    if (response.code == 401 || WebVpnUrl.isLoginLanding(response.casUrl) || XJTULogin.isCasLoginUrl(response.casUrl)) {
        return true
    }
    if (redirect != null && (WebVpnUrl.isLoginLanding(redirect) || XJTULogin.isCasLoginUrl(redirect))) return true
    return call.mode != LibraryRequest.Mode.IMAGE &&
        LibraryBookingQuery.isRedirectedToLogin(response.casText(), response.casUrl.toString())
}

/** 强制丢弃图书馆登录态并重新完成交互式登录。 */
internal suspend fun CampusSession.refreshLibraryLogin() = inSession {
    lock.withLock {
        removeSite(LoginType.LIBRARY)
        webVpnExpired = true
    }
    ensure(LoginType.LIBRARY, interactive = true)
    Unit
}

/** 拉取迎新系统个人档案并观测专业变化。 */
internal suspend fun CampusSession.helloProfile(): HelloProfile = inSession {
    withContext(Dispatchers.IO) {
        lock.withLock {
            hello.value?.takeIf { it.isFreshAt(Clock.System.now().toEpochMilliseconds()) }
                ?.let { return@withLock it }
            val auth = HelloLogin(client, visitor, key)
            authenticate(auth, "hello", "个人信息系统", interactive = false)
            val response = client.exchange(
                CasRequest(
                    HelloProfileQuery.url(HelloProfileQuery.HTTPS_BASE),
                    HelloProfileQuery.headers(HelloProfileQuery.HTTPS_BASE, auth.accessToken, auth.systemType),
                ),
                followRedirects = false,
            )
            if (response.code !in 200..299) throw AuthExpiredException()
            val profile = parseHelloProfile(response.casText(), "个人信息系统")
            currentCoroutineContext().ensureActive()
            lifetime.ensureActive()
            if (profile.sno.isNotBlank() && profile.sno != account.accountId) throw AuthExpiredException()
            runCatching { MajorHistoryStore.observe(account.accountId, hello.value, profile) }
            hello.value = profile
            profile
        }
    }
}

/** 仅允许读取当前会话档案响应中返回的头像地址。 */
internal suspend fun CampusSession.helloPortrait(expectedUrl: String): ByteArray? = inSession {
    if (expectedUrl.isBlank() || hello.value?.pictureUrl != expectedUrl) return@inSession null
    if (!casAtSite(expectedUrl, HelloLogin.BASE_HOST)) return@inSession null
    val response = client.exchange(CasRequest(expectedUrl), followRedirects = false)
    response.casBytes().takeIf { response.code == 200 && it.isNotEmpty() && hello.value?.pictureUrl == expectedUrl }
}

/** 读取学工系统个人资料文档。 */
internal suspend fun CampusSession.studentInfo() = inSession {
    val site = ensure(LoginType.SS, interactive = false)
    studentInfoDoc(SsProfileApi(KtorSsProfileSite(site.client)).load(SsProfileApi.Part.entries))
}

/** 请求校园卡付款码或切换支付方式。 */
internal suspend fun CampusSession.requestPayment(
    endpoint: PaymentEndpoint,
    json: String?,
    interactive: Boolean,
): String = inSession {
    require((endpoint == PaymentEndpoint.SELECTION) == (json != null))
    require(!accessGuardActive())
    require(interactive || endpoint == PaymentEndpoint.CODE)
    requestSite(
        LoginType.CAMPUS_CARD,
        CasRequest(endpoint.url, endpoint.headers, json = json),
        interactive,
        sameOriginOnly = true,
    ).casText()
}

/** 读取校园卡账户与流水数据。 */
internal suspend fun CampusSession.readCard(url: String, interactive: Boolean = true): CampusCardReply = inSession {
    require(url.startsWith(CampusCardLogin.BASE_URL + "/"))
    val type = LoginType.CAMPUS_CARD
    val body = requestSite(type, CasRequest(url), interactive = interactive, sameOriginOnly = true).casText()
    lock.withLock {
        val login = sites[type] as? CampusCardLogin ?: throw AuthExpiredException("校园卡")
        CampusCardReply(body, login.cardAccount.orEmpty(), login.userName.orEmpty(), login.studentNo.orEmpty())
    }
}

private fun CasResponse.casLoginRedirect(): Boolean {
    if (code !in setOf(301, 302, 303, 307, 308)) return false
    val dest = casHeader(HttpHeaders.Location)?.let(casUrl::casResolve) ?: return false
    return dest.isCasOrigin() && XJTULogin.isCasLoginUrl(dest)
}

/** 校验教务（及可选一网通办）凭据有效性并返回更新后的设备指纹与公钥。 */
internal suspend fun CampusSession.verify(includeYwtb: Boolean): AccountVerification = inSession {
    ensure(LoginType.JWXT, interactive = true, fresh = true)
    if (includeYwtb) ensure(LoginType.YWTB, interactive = true)
    AccountVerification(fpVisitorId = visitor, rsaPublicKey = key)
}

/** 经一网通办读取当前账号的身份信息（用于刷新昵称与账号类型）。 */
internal suspend fun CampusSession.fetchProfile(): UserInfo = inSession {
    val auth = ensure(LoginType.YWTB, interactive = false) as YwtbLogin
    val token = auth.idToken?.takeIf { it.isNotBlank() } ?: throw AuthExpiredException()
    val response = exchangeAtSite(
        LoginType.YWTB,
        auth,
        CasRequest(YwtbProfile.URL, YwtbProfile.headers + (YwtbToken.HEADER to token)),
        followRedirects = false,
    )
    if (response.code in 300..399 || response.casUrl != Url(YwtbProfile.URL) || response.code == 401) {
        invalidateSite(LoginType.YWTB, auth)
        throw AuthExpiredException()
    }
    YwtbProfile.parse(response.code, response.casText())
}

/** 校内浏览器链接的票据透传：在学与证明页面走电子凭证网关票据，其余仅对活动详情页签发。 */
internal suspend fun CampusSession.schoolBrowserCookies(url: String): List<String> {
    val vpn = gatewayCodec ?: return emptyList()
    val original = vpn.fromVpnUrl(url) ?: return emptyList()
    if (!EnrollmentCertificate.matches(original)) return activityBrowserCookies(url)
    if (vpn.toVpnUrl(original) != url) return emptyList()
    return inSession {
        lock.withLock {
            val source = sites[LoginType.DZPZ]?.client ?: return@withLock emptyList()
            if (source.isolatedOrigins?.throughVpn != true) return@withLock emptyList()
            source.officialBrowserCookies(url.substringBefore('#')).also { lifetime.ensureActive() }
        }
    }
}
