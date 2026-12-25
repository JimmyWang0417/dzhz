package com.xjtu.toolbox.auth

import com.xjtu.toolbox.lms.LMS_SITE_URL
import com.xjtu.toolbox.lms.LmsDownloadBody
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.media.downloadTimeout
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.network.APP_UA
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.webvpn.WebVpnDenied
import com.xjtu.toolbox.webvpn.WebVpnDeniedException
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpReceivePipeline
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.util.date.GMTDate
import io.ktor.util.reflect.TypeInfo
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

actual typealias CasUrl = Url
actual typealias CasCookieJar = CookiesStorage

internal class CasOriginRejected : IOException("认证跳转地址无效")

internal const val CAS_RESPONSE_LIMIT = 8L * 1024 * 1024

private val universityHost = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)*xjtu\.edu\.cn""", RegexOption.IGNORE_CASE)

internal fun CasUrl.isCasOrigin(): Boolean =
    isHttps && port == 443 && user == null && password == null &&
        host.length <= 253 && host.all { it.code < 128 } && universityHost.matches(host)

internal actual val CasUrl.isHttps: Boolean get() = protocol == URLProtocol.HTTPS
internal actual val CasUrl.casEncodedPath: String get() = encodedPath
internal actual fun CasUrl.casParameter(key: String): String? = parameters[key]
internal actual fun CasUrl.casLastParameter(key: String): String? = parameters.getAll(key)?.lastOrNull()
internal actual fun casService(url: String): String = Url(url).parameters["service"].orEmpty()
internal actual fun casUrlEncoded(value: String): String = value.encodeURLParameter(spaceToPlus = true)
internal actual fun casUrlOrNull(url: String): CasUrl? = runCatching { Url(url) }.getOrNull()
internal actual fun casPlainUrl(url: CasUrl): CasUrl = url
internal actual fun casAtSite(url: String, host: String): Boolean =
    casUrlOrNull(url)?.let { it.isCasOrigin() && it.host.equals(host, ignoreCase = true) } == true

actual class CasAuthRequest internal constructor(internal val request: CasRequest)

internal actual fun casAuthRequest(request: CasRequest, host: String): CasAuthRequest {
    require(casAtSite(request.url, host)) { "鉴权请求地址无效" }
    return CasAuthRequest(request)
}

/** CAS calls are synchronous in the shared site clients. Call only from an I/O worker. */
internal actual class CasLock actual constructor(@Suppress("UNUSED_PARAMETER") fair: Boolean) {
    private val gate = Mutex()
    internal fun lockWith(client: CasClient? = null) {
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
    actual fun unlock() = gate.unlock()
}

internal actual fun CasLock.lock(client: CasClient?) = lockWith(client)

internal actual fun casPause(millis: Long, client: CasClient?) =
    runBlocking(client?.callContext ?: kotlin.coroutines.EmptyCoroutineContext) { delay(millis) }
internal actual fun casArchitecture(): String = ""

actual class CasResponse internal constructor(
    internal val finalUrl: CasUrl,
    actual val code: Int,
    internal val content: ByteArray,
    val headers: Headers,
    internal val route: List<CasUrl> = listOf(finalUrl),
    internal val requestUrl: CasUrl = finalUrl,
) {
    internal val text by lazy { content.decodeToString() }
}

internal actual val CasResponse.casUrl: CasUrl get() = finalUrl
internal actual fun CasResponse.casResponseUrl(): CasUrl = finalUrl
internal actual fun CasResponse.casText(): String = text
internal actual fun CasResponse.casHeader(name: String): String? = headers[name]
internal actual fun CasResponse.casHeaders(name: String): List<String> = headers.getAll(name).orEmpty()
internal actual fun CasResponse.casBytes(): ByteArray = content
internal actual fun CasResponse.casClose() = Unit

/** Preserve host-only cookies and keep a path-agnostic index for school-whitelist browser sync. */
private class CasCookies(private val storage: CookiesStorage) : CookiesStorage {
    private data class CookieKey(val name: String, val domain: String, val hostOnly: Boolean, val path: String)

    private val byKey = MutableStateFlow<Map<CookieKey, Cookie>?>(emptyMap())

    override suspend fun addCookie(requestUrl: Url, cookie: Cookie) {
        val host = requestUrl.host.lowercase()
        val domain = cookie.domain?.trim()?.removePrefix(".")?.lowercase()
        if (!domain.isNullOrEmpty() && host != domain && !host.endsWith(".$domain")) return
        var extensions = cookie.extensions - HOST_ONLY - BROWSER_ISSUER
        val hostOnly = domain.isNullOrEmpty()
        if (hostOnly) extensions += HOST_ONLY to host
        // Record the HTTPS issuer before Ktor fills in defaults or performs domain matching.
        val sessionCookie = currentCoroutineContext()[BrowserSessionCookie]?.cookie
        if (sessionCookie == cookie && requestUrl.isCasOrigin() && cookie.secure &&
            cookie.path?.isBrowserCookiePath() == true && officialLoginCookie(host) == cookie.name
        ) extensions += BROWSER_ISSUER to host
        val stored = cookie.copy(extensions = extensions)
        if (isSchoolCookieHost(host)) {
            val effectiveDomain = if (hostOnly) host else domain!!
            val path = stored.path?.takeIf { it.isNotEmpty() } ?: defaultCookiePath(requestUrl.encodedPath)
            val key = CookieKey(stored.name, effectiveDomain, hostOnly, path)
            val nowMs = Clock.System.now().toEpochMilliseconds()
            val expired = stored.isExpiredAt(nowMs)
            val normalized = if (stored.path.isNullOrEmpty()) stored.copy(path = path) else stored
            byKey.update { current ->
                if (current == null) null
                else if (expired) current - key
                else current + (key to normalized)
            }
        }
        storage.addCookie(requestUrl, stored)
    }

    override suspend fun get(requestUrl: Url): List<Cookie> = storage.get(requestUrl).filter {
        val host = it.extensions[HOST_ONLY]
        host == null || requestUrl.host.equals(host, ignoreCase = true)
    }

    /** Returns non-expired cookies matching [rawHost] across ALL paths (including deep WebVPN paths). */
    suspend fun allForHost(rawHost: String, nowMs: Long = Clock.System.now().toEpochMilliseconds()): List<Cookie> {
        val host = rawHost.trim().lowercase().removeSuffix(".")
        if (!isSchoolCookieHost(host)) return emptyList()
        val snapshot = byKey.value ?: return emptyList()
        val local = LinkedHashMap<CookieKey, Cookie>()
        val expiredKeys = ArrayList<CookieKey>()
        for ((key, cookie) in snapshot) {
            if (cookie.isExpiredAt(nowMs)) {
                expiredKeys += key
                continue
            }
            val matches = if (key.hostOnly) host == key.domain else host == key.domain || host.endsWith(".${key.domain}")
            if (matches) local[key] = cookie
        }
        if (expiredKeys.isNotEmpty()) {
            byKey.update { current -> current?.minus(expiredKeys.toSet()) }
        }
        // Include cookies shared through an underlying store (e.g. AccountGatewayTickets).
        val shared = storage.get(Url("https://$host/"))
        for (cookie in shared) {
            if (cookie.isExpiredAt(nowMs)) continue
            val hostOnly = cookie.extensions[HOST_ONLY] != null || cookie.domain.isNullOrBlank()
            val effectiveDomain = if (hostOnly) cookie.extensions[HOST_ONLY]?.lowercase() ?: host
            else cookie.domain!!.trim().removePrefix(".").lowercase()
            val matches = if (hostOnly) host == effectiveDomain else host == effectiveDomain || host.endsWith(".$effectiveDomain")
            if (!matches) continue
            val path = cookie.path?.takeIf { it.isNotEmpty() } ?: "/"
            val key = CookieKey(cookie.name, effectiveDomain, hostOnly, path)
            if (key !in local) local[key] = if (cookie.path.isNullOrEmpty()) cookie.copy(path = path) else cookie
        }
        return local.values.toList()
    }

    override fun close() {
        byKey.value = null
        storage.close()
    }

    companion object {
        internal const val HOST_ONLY = "CasHostOnly"
    }
}

private const val BROWSER_ISSUER = "CasBrowserIssuer"

/** Exact 16 school whitelist hosts from Android BrowserScreen.kt. */
internal val SCHOOL_COOKIE_HOSTS = listOf(
    "login.xjtu.edu.cn", "cas.xjtu.edu.cn", "org.xjtu.edu.cn",
    "jwxt.xjtu.edu.cn", "ywtb.xjtu.edu.cn",
    "kq.xjtu.edu.cn", "bk-kq.xjtu.edu.cn", "yjs-kq.xjtu.edu.cn",
    "ncard.xjtu.edu.cn", "rg.lib.xjtu.edu.cn", "jwapp.xjtu.edu.cn",
    "lg.xjtu.edu.cn", "lms-new.xjtu.edu.cn", "lms-h5.xjtu.edu.cn", "webvpn.xjtu.edu.cn",
    "identity1.xjtu.edu.cn",
)

internal fun isSchoolCookieHost(raw: String): Boolean {
    val host = raw.trim().lowercase().removeSuffix(".")
    return host.length <= 253 && host.all { it.code < 128 } && universityHost.matches(host)
}

internal fun isSchoolCookieSubdomain(raw: String): Boolean {
    val host = raw.trim().lowercase().removeSuffix(".")
    return host.endsWith(".xjtu.edu.cn") && isSchoolCookieHost(host)
}

/** Matches Android keepOutOfWebView: CAS hosts export only TGC; domain-wide xjtu.edu.cn cookies pass. */
internal fun keepOutOfWebView(name: String, domain: String?, host: String): Boolean {
    val effectiveDomain = domain?.trim()?.removePrefix(".")?.lowercase()?.takeIf { it.isNotEmpty() }
        ?: host.trim().lowercase().removeSuffix(".")
    return (effectiveDomain == "login.xjtu.edu.cn" || effectiveDomain == "cas.xjtu.edu.cn") && name != "TGC"
}

private fun Cookie.isExpiredAt(nowMs: Long): Boolean =
    (maxAge != null && maxAge!! <= 0) || (expires != null && expires!!.timestamp <= nowMs)

private fun defaultCookiePath(encodedPath: String): String {
    if (!encodedPath.startsWith('/')) return "/"
    val lastSlash = encodedPath.lastIndexOf('/')
    return if (lastSlash <= 0) "/" else encodedPath.substring(0, lastSlash)
}

private fun GMTDate.toHttpDateString(): String {
    val dow = dayOfWeek.value.take(3)
    val mon = month.value.take(3)
    fun Int.pad2() = toString().padStart(2, '0')
    fun Int.pad4() = toString().padStart(4, '0')
    return "$dow, ${dayOfMonth.pad2()} $mon ${year.pad4()} ${hours.pad2()}:${minutes.pad2()}:${seconds.pad2()} GMT"
}

private class BrowserSessionCookie(val cookie: Cookie) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<BrowserSessionCookie>
}

private fun browserSessionCookie(headers: Headers, name: String): Cookie? {
    val raw = headers.getAll(HttpHeaders.SetCookie).orEmpty().filter {
        it.substringBefore('=').trim() == name
    }.singleOrNull() ?: return null
    // Ktor can turn invalid lifetime attributes into null and discard the original attributes.
    if (',' in raw || raw.substringAfter(';', "").split(';').any {
        when (it.substringBefore('=').trim().lowercase()) {
            "expires", "max-age", "partitioned" -> true
            else -> false
        }
    }) return null
    return runCatching { parseServerSetCookieHeader(raw) }.getOrNull()
        ?.takeIf { it.name == name && it.maxAge == null && it.expires == null }
}

internal fun officialLoginCookie(host: String): String? = when (host) {
    "login.xjtu.edu.cn", "cas.xjtu.edu.cn" -> "TGC"
    LmsLogin.HOST -> "session"
    WebVpnUrl.INSTITUTION -> "wengine_vpn_ticketwebvpn_xjtu_edu_cn"
    else -> null
}

private fun String.isBrowserCookiePath(): Boolean =
    startsWith('/') && length <= 1024 && all { it in '!'..'~' && it !in ";,\\\"" }

/** One account may resume the gateway across site logins. Application and CAS
 * cookies remain in the site jar, even when their physical hosts are identical. */
internal class AccountGatewayTickets {
    private val tickets = MutableStateFlow<CookiesStorage?>(AcceptAllCookiesStorage())
    private val ticketName = officialLoginCookie(WebVpnUrl.INSTITUTION)

    fun siteStorage(): CookiesStorage = object : CookiesStorage {
        private val local = AcceptAllCookiesStorage()

        override suspend fun addCookie(requestUrl: Url, cookie: Cookie) {
            if (requestUrl.host != WebVpnUrl.INSTITUTION || cookie.name != ticketName) {
                local.addCookie(requestUrl, cookie)
                return
            }
            // A wrapped business response cannot install a credential for another site.
            if (!requestUrl.isCasOrigin() || !WebVpnUrl.isGatewayRoot(requestUrl.encodedPath)) return
            if (cookie.secure && cookie.path == "/" && cookie.domain.isNullOrEmpty()) {
                tickets.value?.addCookie(requestUrl, cookie)
            } else {
                // Nonstandard scoped cookies stay local and never override the account ticket elsewhere.
                local.addCookie(requestUrl, cookie)
            }
        }

        override suspend fun get(requestUrl: Url): List<Cookie> {
            val own = local.get(requestUrl)
            if (requestUrl.host != WebVpnUrl.INSTITUTION || !requestUrl.isCasOrigin() ||
                own.any { it.name == ticketName }) return own
            return own + tickets.value?.get(requestUrl).orEmpty()
        }

        override fun close() = local.close()
    }

    fun close() {
        val active = tickets.value ?: return
        if (tickets.compareAndSet(active, null)) active.close()
    }
}

private val escapedCookieControl = Regex("%(?:[01][0-9a-f]|7f)", RegexOption.IGNORE_CASE)

private fun String.isBrowserCookieValue(): Boolean =
    length in 1..3072 && all { it in '!'..'~' && it !in ";,\\\"" } && !escapedCookieControl.containsMatchIn(this)

/** An account owns one engine, cookie store and lifetime. Never share it across an identity switch. */
actual class CasClient internal constructor(
    private val http: HttpClient,
    private val lifetime: Job,
    private val cookies: CookiesStorage,
    private val landing: (CasUrl) -> Boolean = { false },
    private val caller: MutableStateFlow<Job?> = MutableStateFlow(null),
    internal val isolatedOrigins: IsolatedOrigins? = null,
    internal val reminder: ReminderAccess? = null,
) {
    internal fun forSite(isLanding: (CasUrl) -> Boolean) =
        CasClient(http, lifetime, cookies, isLanding, caller, isolatedOrigins, reminder)

    internal fun guardedBy(access: ReminderAccess) =
        CasClient(http, lifetime, cookies, landing, caller, isolatedOrigins, access)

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

    internal fun singleHopSync(request: CasRequest): CasResponse = runBlocking(callContext) { exchange(request, followRedirects = false) }
    internal fun callSync(request: CasRequest): CasResponse = runBlocking(callContext) { exchange(request) }

    internal fun saveSessionCookieSync(baseUrl: String, value: String) = runBlocking(callContext) {
        val url = casUrlOrNull(baseUrl)?.takeIf { it.isCasOrigin() } ?: throw IOException("认证会话地址无效")
        val target = cookieTarget(url)
        // A gateway origin contains several logical sites. Scope the LMS session to its own prefix.
        val path = if (isolatedOrigins?.throughVpn == true) target.encodedPath else "/"
        cookies.addCookie(
            target,
            Cookie(name = "session", value = value, encoding = CookieEncoding.RAW, path = path, secure = true, httpOnly = true),
        )
    }

    private fun cookieTarget(url: Url): Url {
        val policy = isolatedOrigins ?: return url
        return policy.wire(url) ?: throw CasOriginRejected()
    }

    internal fun cookieValueSync(url: String, name: String): String? = runBlocking(callContext) {
        cookies.get(cookieTarget(Url(url))).firstOrNull { it.name == name }?.value
    }

    /** A foreground session check needs only presence, never a browser handoff payload. */
    internal suspend fun hasLoginTicket(raw: String): Boolean = verifiedTickets(raw).isNotEmpty()

    internal suspend fun officialBrowserCookies(raw: String): List<String> =
        verifiedTickets(raw).map { (path, pair) -> "$pair; Path=$path; Secure; HttpOnly; SameSite=Strict" }

    /**
     * Export cookies across Android's 16 school whitelist domains (plus validated `*.xjtu.edu.cn`
     * [extraDomains]) including business sites, `identity1`, and deep-path WebVPN cookies.
     *
     * Strictly keeps `keepOutOfWebView` (no non-TGC cookies on login/cas) and `restrictToSchool`
     * (never exports to non-`*.xjtu.edu.cn` hosts). Preserves validated `Domain`, `Path`,
     * `Expires`/`Max-Age`, `Secure`, `HttpOnly`, and `SameSite` (defaulting to `Lax`).
     */
    internal suspend fun schoolWhitelistCookies(
        extraDomains: List<String> = emptyList(),
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    ): List<Pair<String, String>> {
        val extras = extraDomains.map { it.trim().lowercase().removeSuffix(".") }
            .filter { it.isNotEmpty() && isSchoolCookieSubdomain(it) }
        val domains = (SCHOOL_COOKIE_HOSTS + extras).distinct()
        val seen = HashSet<Triple<String, String, String>>()
        val installs = mutableListOf<Pair<String, String>>()
        for (domain in domains) {
            val hostCookies = (cookies as? CasCookies)?.allForHost(domain, nowMs)
                ?: cookies.get(Url("https://$domain/"))
            for (cookie in hostCookies) {
                val hostOnly = cookie.extensions[CasCookies.HOST_ONLY] != null || cookie.domain.isNullOrBlank()
                val rawDomain = if (hostOnly) null else cookie.domain!!.trim().removePrefix(".").lowercase()
                val effectiveDomain = rawDomain ?: domain
                if (keepOutOfWebView(cookie.name, rawDomain, domain)) continue
                val path = cookie.path?.takeIf { it.isNotEmpty() } ?: "/"
                if (!seen.add(Triple(cookie.name, effectiveDomain, path))) continue
                val line = serializeSchoolCookie(cookie, domain, nowMs) ?: continue
                installs += "https://$domain/" to line
            }
        }
        lifetime.ensureActive()
        return installs
    }

    private fun serializeSchoolCookie(cookie: Cookie, host: String, nowMs: Long): String? {
        if (cookie.extensions.keys.any { it.equals("partitioned", ignoreCase = true) }) return null
        val name = cookie.name
        if (name.length !in 1..256 || !name.all { it in '!'..'~' && it !in "()<>@,;:\\\"/[]?={}" }) return null
        val hostOnly = cookie.extensions[CasCookies.HOST_ONLY] != null || cookie.domain.isNullOrBlank()
        val cleanDomain = if (hostOnly) null else cookie.domain!!.trim().removePrefix(".").lowercase()
        if (cleanDomain != null) {
            if (!isSchoolCookieHost(cleanDomain)) return null
            if (host != cleanDomain && !host.endsWith(".$cleanDomain")) return null
        } else {
            val recordedHost = cookie.extensions[CasCookies.HOST_ONLY]?.lowercase()
            if (recordedHost != null && recordedHost != host) return null
        }
        if (keepOutOfWebView(name, cleanDomain, host)) return null
        val path = cookie.path?.takeIf { it.isNotEmpty() } ?: "/"
        if (!path.isBrowserCookiePath()) return null
        if (cookie.isExpiredAt(nowMs)) return null
        val wireValue = encodeCookieValue(cookie.value, cookie.encoding)
        if (wireValue.length !in 1..4096 ||
            !wireValue.all { it in '!'..'~' && it !in ";,\\\"" } ||
            escapedCookieControl.containsMatchIn(wireValue)
        ) return null
        val rawSameSite = cookie.extensions.entries
            .firstOrNull { it.key.equals("SameSite", ignoreCase = true) }
            ?.value?.trim()?.lowercase()
        val sameSite = when (rawSameSite) {
            "strict" -> "Strict"
            "lax" -> "Lax"
            "none" -> if (cookie.secure) "None" else "Lax"
            else -> "Lax"
        }
        return buildString {
            append(name).append('=').append(wireValue)
            if (cleanDomain != null) append("; Domain=").append(cleanDomain)
            append("; Path=").append(path)
            if (cookie.maxAge != null) {
                append("; Max-Age=").append(cookie.maxAge)
            } else if (cookie.expires != null) {
                append("; Expires=").append(cookie.expires!!.toHttpDateString())
            }
            if (cookie.secure) append("; Secure")
            if (cookie.httpOnly) append("; HttpOnly")
            append("; SameSite=").append(sameSite)
        }
    }

    /** Match only the selected HTTPS host's own allowlisted, unambiguous session tickets. */
    private suspend fun verifiedTickets(raw: String): Map<String, String> {
        if (!raw.startsWith("https://", ignoreCase = true) ||
            raw.any { it == '\\' || it.isWhitespace() || it.isISOControl() }
        ) return emptyMap()
        val target = casUrlOrNull(raw)?.takeIf { it.isCasOrigin() } ?: return emptyMap()
        val host = target.host.lowercase()
        val authority = raw.drop(8).takeWhile { it !in "/?#" }.lowercase()
        if (authority != host && authority != "$host:443") return emptyMap()
        val name = officialLoginCookie(host) ?: return emptyMap()
        val targetPath = target.encodedPath.ifEmpty { "/" }
        val result = cookies.get(target).mapNotNull { cookie ->
            val path = cookie.path ?: return@mapNotNull null
            if (cookie.name != name || cookie.extensions[BROWSER_ISSUER] != host || !cookie.secure ||
                cookie.maxAge != null || cookie.expires != null ||
                !path.isBrowserCookiePath() || !cookie.value.isBrowserCookieValue()
            ) return@mapNotNull null
            if (targetPath != path && !targetPath.startsWith(if (path.endsWith('/')) path else "$path/")) {
                return@mapNotNull null
            }
            val wireValue = encodeCookieValue(cookie.value, cookie.encoding)
            if (!wireValue.isBrowserCookieValue()) return@mapNotNull null
            path to "$name=$wireValue"
        }
        lifetime.ensureActive()
        // Narrowing Domain can collapse two cookie variants onto the same Path.
        return result.groupBy({ it.first }, { it.second }).mapNotNull { (path, values) ->
            values.distinct().singleOrNull()?.let { path to it }
        }.toMap()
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
            reminder?.checkActive()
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
                    logical.host.equals(Url(LMS_SITE_URL).host, ignoreCase = true)) {
                    return@execute CasResponse(
                        logical, raw.status.value, lmsDownload.receive(raw, mayBeLogin = true), raw.headers, route, target,
                    )
                }
                val channel = raw.bodyAsChannel()
                // Login pages, errors and redirects stay within the normal CAS budget.
                val prefix = if (request.transcriptPdf && raw.status == HttpStatusCode.OK &&
                    logical.host.equals(DzpzLogin.HOST, ignoreCase = true)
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
                val headers = if (policy != null && raw.status.value in 300..399) {
                    policy.redirectHeaders(logical, target, raw.headers)
                } else raw.headers
                CasResponse(logical, raw.status.value, bytes, headers, route, target)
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
            if ((policy == null || policy is AcademicOrigins && policy.type == LoginType.JWAPP) &&
                next.protocol == URLProtocol.HTTP && next.port == 80 &&
                response.code in REDIRECTS && JwappLogin.landingToken(next) != null && landing(next)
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
            client.receivePipeline.intercept(HttpReceivePipeline.Before) {
                // Keep the evidence local to this response while HttpCookies stores its parsed cookie in State.
                val name = officialLoginCookie(subject.call.request.url.host.lowercase())
                val cookie = name?.let { browserSessionCookie(subject.headers, it) }
                if (cookie != null) withContext(BrowserSessionCookie(cookie)) { proceed() }
            }
            client.coroutineContext[Job]?.invokeOnCompletion { engine.close() }
            return CasClient(client, SupervisorJob(), scopedCookies, isolatedOrigins = isolatedOrigins)
        }
    }
}

internal actual fun CasClient.casCookieValue(url: String, name: String): String? = cookieValueSync(url, name)
internal actual fun CasClient.casSaveSessionCookie(baseUrl: String, value: String) = saveSessionCookieSync(baseUrl, value)
internal actual fun CasClient.casCall(request: CasRequest): CasResponse = callSync(request)
internal actual fun CasClient.casCall(request: CasAuthRequest): CasResponse = callSync(request.request)
internal actual fun CasClient.casSingleHop(request: CasRequest): CasResponse = singleHopSync(request)

internal actual fun casClient(
    existingClient: CasClient?,
    cookieJar: CasCookieJar?,
    @Suppress("UNUSED_PARAMETER") requireHttpsCredentials: Boolean,
    isLanding: (CasUrl) -> Boolean,
): CasClient = (existingClient ?: CasClient.create(cookieJar ?: AcceptAllCookiesStorage())).forSite(isLanding)

actual abstract class IclassfaceSite internal constructor() {
    internal abstract suspend fun checkinCallImpl(request: CasRequest): CasResponse
}

internal fun IclassfaceSite(checkinCallImpl: suspend (CasRequest) -> CasResponse): IclassfaceSite =
    object : IclassfaceSite() {
        override suspend fun checkinCallImpl(request: CasRequest): CasResponse = checkinCallImpl(request)
    }

internal actual suspend fun IclassfaceSite.checkinCall(request: CasRequest): CasResponse =
    checkinCallImpl(request)

actual abstract class SsProfileSite internal constructor() {
    internal abstract suspend fun profileCallImpl(request: CasRequest): CasResponse
}

internal fun SsProfileSite(client: CasClient): SsProfileSite =
    object : SsProfileSite() {
        override suspend fun profileCallImpl(request: CasRequest): CasResponse =
            client.exchange(request, followRedirects = request.form == null)
    }

internal actual suspend fun SsProfileSite.profileCall(request: CasRequest): CasResponse =
    profileCallImpl(request)

internal actual fun CasResponse.casLandingUrls(): Sequence<CasUrl> =
    sequence {
        yield(casUrl)
        casHeader("Location")?.let(::casUrlOrNull)?.let { yield(it) }
        yieldAll(casRoute().asReversed().drop(1))
    }

internal actual fun CasResponse.casRoute(): List<CasUrl> = route

private fun String.redactTicket(): String = replace(Regex("""(ticket=)[^&#\s]+"""), "$1…")

internal actual fun CasResponse.logErrorChain(tag: String, loginUrl: String) {
    Log.w(tag, "init: HTTP $code for loginUrl=$loginUrl")
    route.forEachIndexed { i, url ->
        Log.w(tag, "  hop$i ${url.toString().redactTicket()}")
    }
    casHeader(HttpHeaders.Location)?.let {
        Log.w(tag, "  final Location: ${it.redactTicket()}")
    }
    casHeaders(HttpHeaders.SetCookie).takeIf { it.isNotEmpty() }?.let { list ->
        Log.w(tag, "  final Set-Cookie names: ${list.joinToString { it.substringBefore('=') }}")
    }
}

internal actual fun CasUrl.casResolve(location: String): CasUrl? = runCatching {
    URLBuilder(this).apply {
        if (!location.startsWith("#")) parameters.clear()
        fragment = ""
    }.takeFrom(location).build()
}.getOrNull()
internal actual fun CasUrl.casHttpsHost(host: String): CasUrl = URLBuilder(this).apply {
    protocol = URLProtocol.HTTPS
    this.host = host
    port = 443
}.build()
internal actual fun CasUrl.casSetParameter(key: String, value: String): CasUrl =
    URLBuilder(this).apply { parameters[key] = value }.build()
