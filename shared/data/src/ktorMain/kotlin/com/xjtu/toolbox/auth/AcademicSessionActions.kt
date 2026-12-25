package com.xjtu.toolbox.auth

import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.AttendanceRead
import com.xjtu.toolbox.attendance.KqPortalProtocol
import com.xjtu.toolbox.iclassface.IclassfaceLogin
import com.xjtu.toolbox.judge.QmsRequest
import com.xjtu.toolbox.jwapp.JwappEndpoints
import com.xjtu.toolbox.lms.LmsAttachment
import com.xjtu.toolbox.lms.LmsDownloadBody
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.lms.LmsMessageApi
import com.xjtu.toolbox.lms.LmsSavedAttachment
import com.xjtu.toolbox.lms.readLmsAttachment
import com.xjtu.toolbox.lms.readLmsMedia
import com.xjtu.toolbox.lms.streamLmsAttachment
import io.ktor.client.HttpClient
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.io.IOException

/** 考勤门户学期与课表行查询；遇到网关过期时只续登一次并重发只读请求。 */
internal suspend fun CampusSession.portalSchedule(interactive: Boolean) = inSession {
    val site = ensure(LoginType.ATTENDANCE, interactive)
    val portal = site.client
    var renewed = false
    KqPortalProtocol.currentSemester { request ->
        val follow = request.url == AttendanceLogin.LOGIN_URL
        val result = exchangeAtSite(LoginType.ATTENDANCE, site, request, follow)
        if (!renewed && request.json == null && request.form == null &&
            (portal.isolatedOrigins as? AttendanceOrigins)?.requiresLogin(result) == true
        ) {
            renewed = true
            lock.withLock { ensureGateway(portal, interactive) }
            exchangeAtSite(LoginType.ATTENDANCE, site, request, follow)
        } else result
    }
}

/** 考勤系统业务读取；分页接口走 JSON POST，列表接口走 GET。 */
internal suspend fun CampusSession.attendanceRead(
    endpoint: AttendanceRead,
    json: String?,
    interactive: Boolean = true,
): Pair<Int, String> {
    require(endpoint.paged == (json != null))
    val response = readAuthenticated(LoginType.ATTENDANCE, interactive, AttendanceLogin::isExpired) { auth ->
        val site = auth as AttendanceLogin
        val token = site.authToken ?: throw AuthExpiredException(LoginType.ATTENDANCE.label)
        val base = site.resolvedBaseUrl ?: AttendanceLogin.BASE_URL
        CasRequest(
            base + endpoint.path,
            mapOf(
                AttendanceLogin.TOKEN_HEADER to token,
                AttendanceLogin.SYSTEM_HEADER to AttendanceLogin.SYSTEM_VALUE,
            ),
            json = json,
        )
    }
    return response.code to response.casText()
}

/** 快速考勤人脸识别刷卡流水查询。 */
internal suspend fun CampusSession.checkinRecords(request: CasRequest, interactive: Boolean): CasResponse {
    val url = IclassfaceLogin.CHECKIN_URL
    require(request.url == url && request.headers == mapOf("Referer" to url))
    val field = requireNotNull(request.form?.singleOrNull())
    require(field.first == "date" && LocalDate.parse(field.second).toString() == field.second)
    return readAuthenticated(LoginType.ICLASSFACE, interactive, XJTULogin::isAuthFailureResponse) { request }
}

/** 学生评教（QMS）接口调用；写入操作绝不在续登后自动重发。 */
internal suspend fun CampusSession.qms(query: QmsRequest, interactive: Boolean): Pair<Int, String> =
    sessionApi(LoginType.QMS, interactive, query.readOnly, query.request, HttpMethod.parse(query.method))

/** 移动教务成绩与分项详情读取。 */
internal suspend fun CampusSession.readScores(url: String, json: String?, interactive: Boolean): String {
    require(JwappEndpoints.matches(url, json != null))
    return readAuthenticated(LoginType.JWAPP, interactive, JwappLogin::isAuthFailureBody) { site ->
        val token = (site as JwappLogin).authToken ?: throw AuthExpiredException()
        CasRequest(url, mapOf(JwappLogin.TOKEN_HEADER to token), json = json)
    }.casText()
}

/** 强制丢弃移动教务旧令牌并重新完成一次交互式登录。 */
internal suspend fun CampusSession.refreshScoreLogin() = inSession {
    lock.withLock { removeSite(LoginType.JWAPP) }
    ensure(LoginType.JWAPP, interactive = true)
    Unit
}

/** 获取电子凭证系统中的当前登录用户 ID。 */
internal suspend fun CampusSession.transcriptUserId(): String = inSession {
    val login = ensure(LoginType.DZPZ, interactive = true) as DzpzLogin
    login.userId ?: throw AuthExpiredException(LoginType.DZPZ.label)
}

/** 向电子凭证系统发起同源请求（支持成绩单 PDF 响应上限）。 */
internal suspend fun CampusSession.requestTranscript(request: CasRequest): CasResponse = inSession {
    require(casAtSite(request.url, DzpzLogin.HOST) && request.json == null)
    requestSite(LoginType.DZPZ, request, interactive = true, sameOriginOnly = true)
}

/** 思源学堂使用独立的 identity1 PKCE 浏览器会话，不能复用一网通办探活。 */
internal suspend fun CampusSession.prepareLmsBrowserSso(): Unit = inSession {
    lmsWebSso.withLock {
        val site = ensure(LoginType.LMS, interactive = true)
        val alive = probeLmsBrowserSso(site) ?: return@withLock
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

private suspend fun CampusSession.probeLmsBrowserSso(site: XJTULogin): Boolean? = try {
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
    // 探活失败无法断定会话失效，留给浏览器自行完成跳转登录。
    null
}

/** 仅思源学堂使用原始 JSON 读取通道；body 为 null 表示 GET，为空串表示零字节 POST。 */
internal suspend fun CampusSession.requestLms(url: String, body: String?, interactive: Boolean): String = inSession {
    require(url.startsWith(LmsLogin.BASE_URL + "/") && casAtSite(url, LmsLogin.HOST))
    val request = CasRequest(url, LmsLogin.API_HEADERS, json = body)
    requestSite(LoginType.LMS, request, interactive).casText()
}

/** 读取思源学堂附件字节，跳往签名媒体域时切换至匿名禁跳转客户端。 */
internal suspend fun CampusSession.lmsAttachment(
    raw: String,
    name: String,
    mime: String,
    anonymous: HttpClient,
): LmsAttachment = inSession {
    readLmsAttachment(
        raw,
        name,
        mime,
        readLms = { url ->
            requestSite(
                LoginType.LMS,
                CasRequest(url, mapOf("Referer" to LmsLogin.COURSES_URL, "Accept" to "*/*")),
                interactive = true,
                sameOriginOnly = true,
                allowMediaRedirect = true,
            )
        },
        readMedia = { url -> anonymous.readLmsMedia(url) },
    )
}

/** 流式保存思源学堂附件（支持站内直连或匿名媒体跳板）。 */
internal suspend fun CampusSession.saveLmsAttachment(
    raw: String,
    name: String,
    mime: String,
    anonymous: HttpClient,
    write: (ByteArray) -> Unit,
): LmsSavedAttachment = inSession {
    val body = LmsDownloadBody(name, mime, write)
    val streamHook = CasStreamHook { _, response -> body.receive(response, mayBeLogin = true) }
    streamLmsAttachment(
        raw,
        body,
        readLms = { url ->
            requestSite(
                LoginType.LMS,
                CasRequest(url, mapOf("Referer" to LmsLogin.COURSES_URL, "Accept" to "*/*")),
                interactive = true,
                sameOriginOnly = true,
                allowMediaRedirect = true,
                streamHook = streamHook,
            )
        },
        anonymous = anonymous,
    )
}

/** 发送思源学堂已读回执，禁止在后台提醒守卫模式下调用。 */
internal suspend fun CampusSession.markLmsRead(receipt: LmsMessageApi.Receipt): Int = inSession {
    require(!accessGuardActive())
    val request = CasRequest("${LmsLogin.BASE_URL}/${receipt.path}", LmsLogin.API_HEADERS, form = emptyList())
    requestSite(LoginType.LMS, request, interactive = false, sameOriginOnly = true).code
}

// 仅已知只读请求允许在确认会话失效后重登重试一次，每次重试均重建身份请求头。
internal suspend fun CampusSession.readAuthenticated(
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
        if (isAuthenticatedResponseExpired(site, response, text, expired)) {
            invalidateSite(type, site)
        } else {
            if (response.code !in 200..299) throw CampusHttpError(response.code)
            return@inSession response
        }
    }
    throw AuthExpiredException(type.label)
}

internal suspend fun CampusSession.sessionApi(
    type: LoginType,
    interactive: Boolean,
    read: Boolean,
    request: CasRequest,
    method: HttpMethod,
): Pair<Int, String> = inSession {
    require(read || interactive)
    repeat(if (read) 2 else 1) {
        val site = ensure(type, interactive)
        val response = exchangeAtSite(
            type,
            site,
            request,
            followRedirects = false,
            bodyMethod = if (method == HttpMethod.Get) HttpMethod.Post else method,
        )
        currentCoroutineContext().ensureActive()
        val text = response.casText()
        if (isSessionApiExpired(site, response, text)) {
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

private fun isAuthenticatedResponseExpired(
    site: XJTULogin,
    response: CasResponse,
    text: String,
    expired: (String) -> Boolean,
): Boolean {
    if (isGatewayOrCasLogin(site, response)) return true
    if (response.code == 401 || response.code == 403) return true
    return response.code in 200..299 && (expired(text) || isHtmlAuthFailure(text))
}

private fun isSessionApiExpired(site: XJTULogin, response: CasResponse, text: String): Boolean {
    if (isGatewayOrCasLogin(site, response)) return true
    if (response.code == 401 || response.code == 403) return true
    if (response.code !in 200..299) return false
    val htmlType = response.casHeader(HttpHeaders.ContentType)?.contains("text/html", ignoreCase = true) == true
    return htmlType || text.trimStart().startsWith('<')
}

private fun isGatewayOrCasLogin(site: XJTULogin, response: CasResponse): Boolean =
    (site.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(response) == true ||
        response.isCasLoginRedirect()

private fun isHtmlAuthFailure(text: String): Boolean =
    text.trimStart().startsWith('<') && CasLoginPages.isAuthFailureResponse(text)

private fun CasResponse.isCasLoginRedirect(): Boolean {
    if (code !in setOf(301, 302, 303, 307, 308)) return false
    val dest = casHeader(HttpHeaders.Location)?.let(casUrl::casResolve) ?: return false
    return dest.isCasOrigin() && XJTULogin.isCasLoginUrl(dest)
}
