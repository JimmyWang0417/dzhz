package com.xjtu.toolbox.auth

import com.xjtu.toolbox.lms.LMS_SITE_URL
import com.xjtu.toolbox.lms.LmsDownloadBody
import com.xjtu.toolbox.media.downloadTimeout
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.network.APP_UA
import com.xjtu.toolbox.webvpn.WebVpnDenied
import com.xjtu.toolbox.webvpn.WebVpnDeniedException
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.util.reflect.TypeInfo
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.readByteArray

typealias CasUrl = Url
typealias CasCookieJar = CookiesStorage

internal class CasOriginRejected : IOException("认证跳转地址无效")

internal const val CAS_RESPONSE_LIMIT = 8L * 1024 * 1024

private val universityHost = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)*xjtu\.edu\.cn""", RegexOption.IGNORE_CASE)

internal fun CasUrl.isCasOrigin(): Boolean =
    isHttps && port == 443 && user == null && password == null &&
        host.length <= 253 && host.all { it.code < 128 } && universityHost.matches(host)

internal val CasUrl.isHttps get() = protocol == URLProtocol.HTTPS
internal val CasUrl.casEncodedPath: String get() = encodedPath
internal fun CasUrl.casParameter(key: String): String? = parameters[key]
internal fun CasUrl.casLastParameter(key: String): String? = parameters.getAll(key)?.lastOrNull()
internal fun casService(url: String) = Url(url).parameters["service"].orEmpty()
internal fun casUrlEncoded(value: String) = value.encodeURLParameter(spaceToPlus = true)
internal fun casUrlOrNull(url: String) = runCatching { Url(url) }.getOrNull()
internal fun casPlainUrl(url: CasUrl): CasUrl = url
internal fun casAtSite(url: String, host: String): Boolean =
    casUrlOrNull(url)?.let { it.isCasOrigin() && it.host.equals(host, ignoreCase = true) } == true

class CasAuthRequest internal constructor(internal val request: CasRequest)

internal fun casAuthRequest(request: CasRequest, host: String): CasAuthRequest {
    require(casAtSite(request.url, host)) { "鉴权请求地址无效" }
    return CasAuthRequest(request)
}

/** CAS calls are synchronous in the shared site clients. Call only from an I/O worker. */
internal class CasLock(@Suppress("UNUSED_PARAMETER") fair: Boolean) {
    private val gate = Mutex()
    fun lock(client: CasClient? = null) {
        // A cancelled runBlocking may throw after lock() has already returned.
        var acquired = false
        try {
            runBlocking(client?.callContext ?: kotlin.coroutines.EmptyCoroutineContext) {
                gate.lock()
                acquired = true
            }
        } catch (failure: Throwable) {
            if (acquired) gate.unlock()
            throw failure
        }
    }
    fun unlock() = gate.unlock()
}

internal fun casPause(millis: Long, client: CasClient?) =
    runBlocking(client?.callContext ?: kotlin.coroutines.EmptyCoroutineContext) { delay(millis) }
internal fun casArchitecture() = ""

class CasResponse internal constructor(
    val casUrl: CasUrl,
    val code: Int,
    internal val content: ByteArray,
    val headers: Headers,
    internal val route: List<CasUrl> = listOf(casUrl),
    internal val requestUrl: CasUrl = casUrl,
) {
    internal val text by lazy { content.decodeToString() }
    internal fun casHeader(name: String): String? = headers[name]
    internal fun casHeaders(name: String): List<String> = headers.getAll(name).orEmpty()
}

internal fun CasResponse.casResponseUrl(): CasUrl = casUrl
internal fun CasResponse.casText(): String = text
internal fun CasResponse.casBytes(): ByteArray = content
internal inline fun <T> CasResponse.casUse(block: (CasResponse) -> T): T = block(this)

/** Preserve host-only cookies in Ktor stores that match their default domain against subdomains. */
private class CasCookies(private val storage: CookiesStorage) : CookiesStorage {
    override suspend fun addCookie(requestUrl: Url, cookie: Cookie) {
        val host = requestUrl.host.lowercase()
        val domain = cookie.domain?.removePrefix(".")?.lowercase()
        if (!domain.isNullOrEmpty() && host != domain && !host.endsWith(".$domain")) return
        val extensions = cookie.extensions - HOST_ONLY
        storage.addCookie(
            requestUrl,
            if (domain.isNullOrEmpty()) cookie.copy(extensions = extensions + (HOST_ONLY to host))
            else cookie.copy(extensions = extensions),
        )
    }

    override suspend fun get(requestUrl: Url): List<Cookie> = storage.get(requestUrl).filter {
        val host = it.extensions[HOST_ONLY]
        host == null || requestUrl.host.equals(host, ignoreCase = true)
    }

    override fun close() = storage.close()

    companion object {
        private const val HOST_ONLY = "CasHostOnly"
    }
}

/** An account owns one engine, cookie store and lifetime. Never share it across an identity switch. */
class CasClient internal constructor(
    private val http: HttpClient,
    private val lifetime: Job,
    private val cookies: CookiesStorage,
    private val landing: (CasUrl) -> Boolean = { false },
    private val caller: MutableStateFlow<Job?> = MutableStateFlow(null),
    internal val isolatedOrigins: IsolatedOrigins? = null,
) {
    internal fun forSite(isLanding: (CasUrl) -> Boolean) =
        CasClient(http, lifetime, cookies, isLanding, caller, isolatedOrigins)

    internal val callContext: Job get() = caller.value ?: lifetime

    // CampusSession serializes authentication. All site views share this binding, including
    // MFA callbacks on other workers. A failed request must not cancel the surrounding screen.
    internal suspend fun <T> withCasCaller(block: suspend () -> T): T {
        val operation = SupervisorJob(currentCoroutineContext().job)
        if (!caller.compareAndSet(null, operation)) {
            operation.cancel()
            error("Overlapping authentication on the same session")
        }
        val closed = lifetime.invokeOnCompletion { operation.cancel() }
        try {
            return block()
        } finally {
            closed.dispose()
            caller.compareAndSet(operation, null)
            operation.cancel()
        }
    }

    internal fun close() {
        lifetime.cancel()
        http.close()
    }

    internal fun casSingleHop(request: CasRequest): CasResponse = runBlocking(callContext) { exchange(request, followRedirects = false) }
    internal fun casCall(request: CasRequest): CasResponse = runBlocking(callContext) { exchange(request) }
    fun casCall(request: CasAuthRequest): CasResponse = casCall(request.request)

    internal fun casSaveSessionCookie(baseUrl: String, value: String) = runBlocking(callContext) {
        val url = casUrlOrNull(baseUrl)?.takeIf { it.isCasOrigin() } ?: throw IOException("认证会话地址无效")
        cookies.addCookie(
            url,
            Cookie(name = "session", value = value, encoding = CookieEncoding.RAW, path = "/", secure = true, httpOnly = true),
        )
    }

    internal fun casCookieValue(url: String, name: String): String? = runBlocking(callContext) {
        cookies.get(Url(url)).firstOrNull { it.name == name }?.value
    }

    internal suspend fun exchange(
        request: CasRequest,
        followRedirects: Boolean = true,
        sameOriginOnly: Boolean = false,
        bodyMethod: HttpMethod = HttpMethod.Post,
        lmsDownload: LmsDownloadBody? = null,
    ): CasResponse {
        if (bodyMethod != HttpMethod.Post) {
            require(!followRedirects && request.json != null && request.form == null &&
                (bodyMethod == HttpMethod.Put || bodyMethod == HttpMethod.Patch))
        }
        val policy = isolatedOrigins
        if (policy != null && request.url.any { it == '\\' || it.isISOControl() }) {
            throw IOException("认证请求地址无效")
        }
        var current = casUrlOrNull(request.url) ?: throw IOException("认证请求地址无效")
        var forwardBody = request.form != null || request.json != null
        var forwardHeaders = true
        val route = mutableListOf<CasUrl>()
        repeat(20) {
            val target = if (policy == null) current.takeIf { it.isCasOrigin() } else policy.wire(current)
            if (target == null) throw CasOriginRejected()
            val logical = if (policy == null) target else policy.logical(target) ?: throw CasOriginRejected()
            route += logical
            if (forwardBody && policy != null && !policy.canPost(logical)) throw CasOriginRejected()
            if (landing(logical)) return CasResponse(logical, 200, byteArrayOf(), Headers.Empty, route, target)
            val response = http.prepareRequest(target) {
                if (lmsDownload != null) downloadTimeout()
                if (!forwardHeaders || request.headers.keys.none { it.equals(HttpHeaders.UserAgent, true) }) {
                    headers.append(HttpHeaders.UserAgent, APP_UA)
                }
                if (forwardHeaders) request.headers.forEach { (k, v) ->
                    val value = if (policy == null) v else policy.header(k, v)
                    if (value != null) headers.append(k, value)
                }
                if (forwardBody) {
                    method = bodyMethod
                    request.form?.let { fields ->
                        val form = FormDataContent(Parameters.build { fields.forEach { (k, v) -> append(k, v) } })
                        setBody(form, TypeInfo(FormDataContent::class))
                    }
                    request.json?.let {
                        if (HttpHeaders.ContentType !in headers) contentType(ContentType.Application.Json)
                        setBody(it, TypeInfo(String::class))
                    }
                }
            }.execute { raw ->
                if (lmsDownload != null && !forwardBody && raw.status == HttpStatusCode.OK &&
                    current.host.equals(Url(LMS_SITE_URL).host, ignoreCase = true)) {
                    return@execute CasResponse(
                        current, raw.status.value, lmsDownload.receive(raw, mayBeLogin = true), raw.headers, route,
                    )
                }
                val channel = raw.bodyAsChannel()
                // Login pages, errors and redirects stay within the normal CAS budget.
                val prefix = if (request.transcriptPdf && raw.status == HttpStatusCode.OK &&
                    current.host.equals(DzpzLogin.HOST, ignoreCase = true)
                ) channel.readRemaining(5).readByteArray() else byteArrayOf()
                val pdf = prefix.hasPdfHeader()
                val limit = if (pdf) TRANSCRIPT_PDF_LIMIT else CAS_RESPONSE_LIMIT
                val content = Buffer()
                content.write(prefix)
                channel.readRemaining(limit + 1 - prefix.size).transferTo(content)
                if (content.size > limit) throw IOException(if (pdf) "成绩单 PDF 过大" else "认证响应过大")
                if (pdf) raw.contentLength()?.let { expected ->
                    if (content.size != expected) throw IOException("成绩单 PDF 下载不完整")
                }
                val bytes = content.readByteArray()
                if (policy?.throughVpn == true &&
                    raw.headers[HttpHeaders.ContentType]?.contains("html", ignoreCase = true) == true &&
                    WebVpnDenied.isDeniedPage(bytes.decodeToString(endIndex = minOf(bytes.size, WebVpnDenied.PEEK_BYTES.toInt())))
                ) throw WebVpnDeniedException()
                CasResponse(logical, raw.status.value, bytes, raw.headers, route, target)
            }
            if (!followRedirects || response.code !in REDIRECTS) return response
            val location = response.headers[HttpHeaders.Location] ?: throw IOException("认证跳转缺少地址")
            // takeFrom on a populated builder appends the previous query to the redirect.
            // CAS tickets, state and service arguments must never follow a later Location.
            if (policy != null && location.any { it == '\\' || it.isISOControl() }) throw CasOriginRejected()
            val next = target.casResolve(location) ?: throw CasOriginRejected()
            val nextWire = if (policy == null) next.takeIf { it.isCasOrigin() } else policy.wire(next)
            val nextLogical = if (policy == null) nextWire else nextWire?.let(policy::logical)
            val sameOrigin = nextLogical != null && nextLogical.host.equals(logical.host, ignoreCase = true) &&
                nextLogical.protocol == logical.protocol && nextLogical.port == logical.port
            if (sameOriginOnly && !sameOrigin) return response
            // The university's JWAPP callback can be an HTTP Location. Consume only
            // the recognized terminal URL in memory. Never request it or replay a body.
            if (policy == null && next.protocol == URLProtocol.HTTP && next.port == 80 &&
                next.user == null && next.password == null && next.host == "jwapp.xjtu.edu.cn" &&
                next.encodedPath == "/app/index" && response.code in 301..303 && landing(next)
            ) return CasResponse(next, 200, byteArrayOf(), Headers.Empty)
            if (nextLogical == null) throw CasOriginRejected()
            if (response.code != 307 && response.code != 308) forwardBody = false
            if (!sameOrigin && forwardBody) throw IOException("认证请求不能跨站重发")
            forwardHeaders = forwardHeaders && sameOrigin
            current = next
        }
        throw IOException("认证跳转过多")
    }

    companion object {
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        internal fun create(
            cookies: CookiesStorage = AcceptAllCookiesStorage(),
            engine: HttpClientEngine = toolboxEngine(),
            isolatedOrigins: IsolatedOrigins? = null,
        ): CasClient {
            val scopedCookies = CasCookies(cookies)
            val client = HttpClient(engine) {
                expectSuccess = false
                followRedirects = false
                install(HttpTimeout) { requestTimeoutMillis = 30_000 }
                install(HttpCookies) { storage = scopedCookies }
            }
            client.coroutineContext[Job]?.invokeOnCompletion { engine.close() }
            return CasClient(client, SupervisorJob(), scopedCookies, isolatedOrigins = isolatedOrigins)
        }
    }
}

internal fun casClient(
    existingClient: CasClient?,
    cookieJar: CasCookieJar?,
    @Suppress("UNUSED_PARAMETER") requireHttpsCredentials: Boolean,
    isLanding: (CasUrl) -> Boolean,
): CasClient = (existingClient ?: CasClient.create(cookieJar ?: AcceptAllCookiesStorage())).forSite(isLanding)

class IclassfaceSite internal constructor(internal val checkinCall: suspend (CasRequest) -> CasResponse)

typealias SsProfileSite = CasClient

internal suspend fun SsProfileSite.profileCall(request: CasRequest): CasResponse =
    exchange(request, followRedirects = request.form == null)

internal fun CasResponse.casLandingUrls(): Sequence<CasUrl> =
    sequence {
        yield(casUrl)
        casHeader("Location")?.let(::casUrlOrNull)?.let { yield(it) }
        yieldAll(casRoute().asReversed().drop(1))
    }

internal fun CasResponse.casRoute(): List<CasUrl> = route
internal fun CasUrl.casResolve(location: String): CasUrl? = runCatching {
    URLBuilder(this).apply {
        if (!location.startsWith("#")) parameters.clear()
        fragment = ""
    }.takeFrom(location).build()
}.getOrNull()
internal fun CasUrl.casHttpsHost(host: String): CasUrl = URLBuilder(this).apply {
    protocol = URLProtocol.HTTPS
    this.host = host
    port = 443
}.build()
internal fun CasUrl.casSetParameter(key: String, value: String): CasUrl =
    URLBuilder(this).apply { parameters[key] = value }.build()
