// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.schedule.SiteSchedules
import com.xjtu.toolbox.schedule.CLASSROOM_SITE
import com.xjtu.toolbox.jiaocai1.Jiaocai1Api
import com.xjtu.toolbox.lms.KtorLmsChannel
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.IOException

/**
 * 会话里一个站点的通道，取数类用它发请求。跟着会话走，换账号后就作废。
 *
 * [interactive] 为假时不弹验证码、不发短信，也不许改数据。
 */
internal fun CampusSession.channel(type: LoginType, interactive: Boolean = true): SiteChannel = when (type) {
    LoginType.JIAOCAI -> TextbookChannel(this)
    LoginType.LMS -> KtorLmsChannel(CampusChannel(this, type, interactive), lmsIdentity)
    else -> CampusChannel(this, type, interactive)
}

internal fun CampusSession.classroomChannel(interactive: Boolean): SiteChannel = ClassroomChannel(this, interactive)

/** 考勤门户与智慧教室平台的课表。用户在等时可以弹验证码。 */
internal fun CampusSession.alternateSchedules(allowPrompt: Boolean = true) = SiteSchedules { key, userInitiated ->
    val interactive = userInitiated && allowPrompt
    if (key == CLASSROOM_SITE) classroomChannel(interactive)
    else channel(LoginType.ATTENDANCE, interactive).also { it.ensureLogin() }
}

private fun CampusSession.prepare(interactive: Boolean, call: SiteCall) {
    if (call != SiteCall.REPEATABLE && call != SiteCall.SUBMIT) return
    check(interactive) { "后台取数不能改数据" }
    requireForeground()
}

private class CampusChannel(
    private val session: CampusSession,
    private val type: LoginType,
    private val interactive: Boolean,
) : SiteChannel {
    private val key = type.siteKey()
    override val siteName: String get() = type.label
    override val loginEpoch: Long get() = session.loginEpoch(type)

    override fun token(name: String): String? = session.loginOf(type)?.let { SiteRules.tokens(it)[name] }

    private suspend fun mayPrompt() = interactive && currentCoroutineContext()[SilentReAuth] == null

    override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean): Unit =
        session.inSession {
            // 发现失效之后别的请求已经登好了，就不再登一次
            if (force && staleEpoch !in 0 until loginEpoch) session.invalidateSite(type)
            session.ensure(type, mayPrompt() && !silent)
        }

    override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply =
        session.inSession {
            session.prepare(interactive, call)
            if (call == SiteCall.RAW) return@inSession raw(request, followRedirects)
            val attempts = if (call == SiteCall.SUBMIT) 1 else 2
            repeat(attempts) { attempt ->
                val login = session.ensure(type, mayPrompt())
                val response = exchange(login, decorated(login, request), method, followRedirects)
                currentCoroutineContext().ensureActive()
                // 刚重登过还是 403，就是没有权限，由取数类解释
                val denied = attempt > 0 && response.code == 403
                if (denied || !expired(login, response)) {
                    if (!response.casUrl.host.equals(Url(request.url).host, ignoreCase = true)) {
                        throw IOException("校园请求跳转到非预期站点")
                    }
                    // 场馆的老页面有的是 GBK
                    return@inSession if (type == LoginType.VENUE) response.toReply(decode = ::decodeCampusText) else response.toReply()
                }
                session.invalidateSite(type, login)
            }
            throw AuthExpiredException(type.label)
        }

    private fun decorated(login: XJTULogin, request: CasRequest): CasRequest {
        val tokens = SiteRules.tokens(login)
        // 表单的 Content-Type 由网络库按正文生成，不能自己写
        val own = if (request.form == null) request.headers
        else request.headers.filterKeys { !it.equals(HttpHeaders.ContentType, ignoreCase = true) }
        return CasRequest(request.url, own + SiteRules.headers(key) { tokens[it] }, request.form, request.json, request.transcriptPdf)
    }

    private suspend fun exchange(login: XJTULogin, request: CasRequest, method: String?, follow: Boolean): CasResponse {
        val get = request.form == null && request.json == null
        val isolated = login.client.isolatedOrigins != null
        return session.exchangeAtSite(
            type, login, request,
            // 其余站点的接口不会跳转，跳转就是登录失效
            followRedirects = follow && type in FOLLOWING && (get || !isolated),
            bodyMethod = if (get || method == null) HttpMethod.Post else HttpMethod.parse(method),
            sameOriginOnly = type in SAME_ORIGIN,
        )
    }

    /** 门户认自己的会话，不判站点登录；只有网关过期时续上再发一次。 */
    private suspend fun raw(request: CasRequest, follow: Boolean): SiteReply {
        val login = session.ensure(type, mayPrompt())
        val get = request.form == null && request.json == null
        suspend fun once() = session.exchangeAtSite(type, login, request, followRedirects = follow)
        val first = once()
        val gatewayGone = get && (login.client.isolatedOrigins as? RestrictedCasOrigins)?.requiresLogin(first) == true
        if (!gatewayGone) return first.toReply()
        session.reopenGateway(type, mayPrompt())
        return once().toReply()
    }

    private fun expired(login: XJTULogin, response: CasResponse): Boolean {
        val origins = login.client.isolatedOrigins
        if ((origins as? RestrictedCasOrigins)?.requiresLogin(response) == true) return true
        if (origins is VenueOrigins) return origins.expired(response)
        val landed = response.casUrl
        val next = if (response.code !in 300..399) null
        else response.casHeader(HttpHeaders.Location)?.let(landed::casResolve)
        if (landed.isLoginPage() || next?.isLoginPage() == true) return true
        if (SiteRules.authStatus(key, response.code)) return true
        val contentType = response.casHeader(HttpHeaders.ContentType).orEmpty()
        if (listOf("pdf", "image", "octet-stream").any { it in contentType.lowercase() }) return false
        val text = response.casText()
        return CasLoginPages.isAuthFailureResponse(text) || SiteRules.expired(key, landed.encodedPath, contentType, text)
    }

    private fun Url.isLoginPage(): Boolean =
        WebVpnUrl.isLoginLanding(this) || XJTULogin.casPath(this) != null || host == CampusOAuth.HOST ||
            type == LoginType.DZPZ && DzpzLogin.isLoginEntry(this)

    override suspend fun image(url: String, referer: String?): ByteArray? = try {
        session.inSession {
            when (type) {
                LoginType.COUPON -> session.couponImage(url)
                LoginType.SS -> session.activityCover(url, referer.orEmpty())
                else -> null
            }
        }
    } catch (_: IOException) {
        null
    }

    private companion object {
        val FOLLOWING = setOf(LoginType.JWXT, LoginType.LMS, LoginType.DZPZ, LoginType.CAMPUS_CARD, LoginType.SS)
        val SAME_ORIGIN = setOf(LoginType.DZPZ, LoginType.CAMPUS_CARD)
    }
}

/** 教材中心与全文库：校内外走哪条路由会话边试边定，见 [CampusSession.textbookRequest]。 */
private class TextbookChannel(private val session: CampusSession) : SiteChannel {
    override val siteName: String get() = LoginType.JIAOCAI.label
    override val loginEpoch: Long get() = 0
    override fun token(name: String): String? = null

    override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) = Unit

    override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply {
        check(call == SiteCall.READ || call == SiteCall.RAW) { "教材站只能查询" }
        val target = Url(request.url)
        // 封面地址里有 http 的，同一台主机统一走 https；旧阅读器在 9088 端口，只有 http
        val url = if (target.host == Jiaocai1Api.HOST && target.protocol == URLProtocol.HTTP && target.port == 80) {
            URLBuilder(target).apply { protocol = URLProtocol.HTTPS; port = 443 }.buildString()
        } else request.url
        return session.textbookRequest(
            CasRequest(url, request.headers, request.form), followRedirects = followRedirects, sameOriginOnly = !followRedirects,
        ).let { it.toReply(it.requestUrl) }
    }

    override suspend fun image(url: String, referer: String?): ByteArray? = null
}

private class ClassroomChannel(private val session: CampusSession, private val interactive: Boolean) : SiteChannel {
    override val siteName: String get() = "智慧教室平台"
    override val loginEpoch: Long get() = 0
    override fun token(name: String): String? = null

    override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) = Unit

    override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply =
        session.inSession { session.classroomRead(request, interactive).toReply() }

    override suspend fun image(url: String, referer: String?): ByteArray? = null
}

private fun CasResponse.toReply(url: CasUrl = casUrl, decode: (ByteArray) -> String = { it.decodeToString() }) = SiteReply(
    code, url.toString(), casBytes(), casHeader(HttpHeaders.ContentType).orEmpty(), casHeader(HttpHeaders.Location), decode,
)

/** 餐券图片。没登录时用不带令牌的客户端，全部经网关时没有这样的客户端，就不取。 */
private suspend fun CampusSession.couponImage(url: String): ByteArray? {
    val target = casUrlOrNull(url)?.takeIf { it.isCasOrigin() } ?: return null
    val transport = loginOf(LoginType.COUPON)?.client ?: if (allSitesViaWebVpn) return null else client
    val response = transport.exchange(CasRequest(target.toString()), followRedirects = false)
    return response.casBytes().takeIf { response.code in 200..299 }
}

/** 活动封面，只从活动页引用的地址取。 */
private suspend fun CampusSession.activityCover(url: String, referer: String): ByteArray? {
    val target = casUrlOrNull(url) ?: return null
    if (referer != SsActivityApi.ACTIVITY_INDEX || !SsOrigins.acceptsCover(target)) return null
    val login = ensure(LoginType.SS, interactive = true)
    val response = exchangeAtSite(
        LoginType.SS, login, CasRequest(url, mapOf(HttpHeaders.Referrer to referer)), followRedirects = false,
    )
    return response.casBytes().takeIf {
        response.code in 200..299 && response.casHeader(HttpHeaders.ContentType)?.startsWith("image") == true
    }
}
