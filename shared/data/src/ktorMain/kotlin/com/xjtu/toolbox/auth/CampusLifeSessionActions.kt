// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.AccountVerification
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
import com.xjtu.toolbox.library.LibraryBookingQuery
import com.xjtu.toolbox.library.LibraryRequest
import com.xjtu.toolbox.library.LibraryResponse
import com.xjtu.toolbox.qrlogin.CasQrLogin
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.HttpHeaders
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

/** 仅在统一认证扫码授权页与确认页之间执行一次用户主动请求，禁止在后台守卫模式下调用。 */
internal suspend fun CampusSession.qrCall(call: CasQrLogin.Request): CasQrLogin.Response = inSession {
    requireForeground()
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
    val expired = response.code == 401 || response.casLoginRedirect() ||
        (owner.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true
    CasQrLogin.Response(response.code, if (call.confirm) response.casText() else "", expired)
}

/** 仅向场馆预订网关的初始 OAuth 跳板暴露现有会话票据。 */
internal suspend fun CampusSession.venueBrowserCookies(url: String): List<String> = inSession {
    val login = loginOf(LoginType.VENUE) as? VenueLogin ?: return@inSession emptyList()
    val target = login.client.isolatedOrigins?.wire(Url(VenueLogin.VENUE_OAUTH_URL)) ?: return@inSession emptyList()
    if (target.host != WebVpnUrl.INSTITUTION || url != target.toString()) return@inSession emptyList()
    listOfNotNull(login.client.officialBrowserCookies(url).singleOrNull())
}

/** 仅允许团体活动报名页获取当前学工网关票据。 */
internal suspend fun CampusSession.activityBrowserCookies(url: String): List<String> = inSession {
    val login = loginOf(LoginType.SS) as? SsLogin ?: return@inSession emptyList()
    val index = login.client.isolatedOrigins?.wire(Url(SsActivityApi.ACTIVITY_INDEX)) ?: return@inSession emptyList()
    val rawId = url.substringAfter(index.toString() + SsActivityApi.DETAIL_FRAGMENT, "")
    val id = decodeUrlComponentOrNull(rawId) ?: return@inSession emptyList()
    if (id.isBlank() || gatewayCodec?.toVpnUrl(SsActivityApi.detailWebUrl(id)) != url) return@inSession emptyList()
    login.client.officialBrowserCookies(url.substringBefore('#'))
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
        val site = ensure(LoginType.FITNESS, interactive = interactive) as KtorFitnessLogin
        val call = request(site)
        val response = try {
            exchangeAtSite(LoginType.FITNESS, site, call, followRedirects = false)
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            if (write) throw SportsWriteUncertainException(failure)
            throw failure
        }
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
    if (call.mode != LibraryRequest.Mode.READ) requireForeground()
    val type = LoginType.LIBRARY
    val proxy = LibraryGateway(CampusSession.LIBRARY_GATEWAY, CampusSession.WEBVPN_HOST)
    val request = proxy.request(call)
    val mayRetry = call.mode == LibraryRequest.Mode.READ || call.mode == LibraryRequest.Mode.IMAGE
    val attempts = if (mayRetry) 2 else 1
    repeat(attempts) { attempt ->
        val site = ensure(type, call.interactive)
        val reply = followLibraryRequest(proxy, call, request, mayRetry)
        if (reply != null) return@inSession reply
        invalidateSite(type, site)
        if (attempt + 1 == attempts) throw AuthExpiredException(type.label)
    }
    throw AuthExpiredException(type.label)
}

private suspend fun CampusSession.followLibraryRequest(
    proxy: LibraryGateway,
    call: LibraryRequest,
    initial: CasRequest,
    mayRetry: Boolean,
): LibraryResponse? {
    var next = initial
    for (hop in 0..5) {
        val response = client.exchange(next, followRedirects = false)
        currentCoroutineContext().ensureActive()
        val location = response.casHeader(HttpHeaders.Location)
        val redirect = if (response.code in 300..399 && location != null) {
            proxy.resolve(response, location)
        } else null
        if (isLibraryExpired(call, response, redirect)) return null
        if (redirect != null && mayRetry && response.code in setOf(301, 302, 303, 307, 308)) {
            val canonical = proxy.libraryUrl(redirect) ?: throw IOException("图书馆跳转地址无效")
            // GET 重定向只允许继续读取同一图书馆服务。
            next = proxy.request(call.copy(url = canonical))
        } else {
            return proxy.response(response, redirect, call.mode)
        }
        if (hop == 5) throw IOException("图书馆跳转过多")
    }
    throw IOException("图书馆跳转过多")
}

private fun isLibraryExpired(call: LibraryRequest, response: CasResponse, redirect: Url?): Boolean {
    if (response.code == 401 || WebVpnUrl.isLoginLanding(response.casUrl)) return true
    if (redirect != null && (WebVpnUrl.isLoginLanding(redirect) || XJTULogin.isCasLoginUrl(redirect))) return true
    return call.mode != LibraryRequest.Mode.IMAGE &&
        LibraryBookingQuery.isRedirectedToLogin(response.casText(), response.casUrl.toString())
}

/** 强制丢弃图书馆登录态并重新完成交互式登录。 */
internal suspend fun CampusSession.refreshLibraryLogin() = inSession {
    invalidateSite(LoginType.LIBRARY)
    ensure(LoginType.LIBRARY, interactive = true)
    Unit
}

/** 自动补全个人档案和报告时只允许静默登录。 */
internal suspend fun CampusSession.helloProfile(interactive: Boolean = false): HelloProfile = inSession {
    withContext(Dispatchers.IO) {
        route(client).gate.withLock(foreground = !isSilent(interactive)) {
            val auth = HelloLogin(client, visitor, key)
            client.withCasCaller {
                auth.authenticateSite(
                    account.accountId,
                    account.password,
                    "hello",
                    "个人信息系统",
                    XJTULogin.AccountType.UNDERGRADUATE,
                    silentLogin = isSilent(interactive),
                    mfa = mfa,
                ) {
                    currentCoroutineContext().ensureActive()
                }
            }
            val response = client.exchange(
                CasRequest(
                    HelloProfileQuery.url(HelloProfileQuery.HTTPS_BASE),
                    HelloProfileQuery.headers(HelloProfileQuery.HTTPS_BASE, auth.accessToken, auth.systemType),
                ),
                followRedirects = false,
            )
            val profile = parseHelloProfile(response.casText(), "个人信息系统")
            currentCoroutineContext().ensureActive()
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

private fun CasResponse.casLoginRedirect(): Boolean {
    if (code !in setOf(301, 302, 303, 307, 308)) return false
    val dest = casHeader(HttpHeaders.Location)?.let(casUrl::casResolve) ?: return false
    return dest.isCasOrigin() && XJTULogin.isCasLoginUrl(dest)
}

/** 真登一次教务（及可选一网通办）来验账号密码，返回更新后的设备指纹与公钥。只在刚建的会话上用：它没有任何 cookie，一定要交密码。 */
internal suspend fun CampusSession.verify(includeYwtb: Boolean): AccountVerification = inSession {
    ensure(LoginType.JWXT, interactive = true)
    if (includeYwtb) warmUpYwtb { ensure(LoginType.YWTB, interactive = true) }
    AccountVerification(fpVisitorId = visitor, rsaPublicKey = key)
}

/** 校内浏览器链接的票据透传，当前仅对活动详情页签发。 */
internal suspend fun CampusSession.schoolBrowserCookies(url: String): List<String> =
    activityBrowserCookies(url)
