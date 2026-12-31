// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.browser.keepOutOfWebView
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
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpReceivePipeline
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.util.date.GMTDate
import io.ktor.util.reflect.TypeInfo
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Clock

actual typealias CasUrl = Url
actual typealias CasCookieJar = CookiesStorage

/** 认证请求或跳转目标越出允许域名时抛出。带上被拦下的地址方便排查，参数里可能有票据，只留到路径。 */
internal class CasOriginRejected(
    target: String? = null,
    /** 网关要跳去它代理的另一个站点；说明网关自己是登着的。 */
    val toProxiedSite: Boolean = false,
) : IOException(
    if (target == null) "认证跳转地址无效" else "认证跳转地址无效：${target.substringBefore('?').substringBefore('#').take(160)}",
)

internal const val CAS_RESPONSE_LIMIT = 8L * 1024 * 1024

private val universityHost = Regex(
    """(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)*xjtu\.edu\.cn""",
    RegexOption.IGNORE_CASE,
)

private val escapedCookieControl = Regex("%(?:[01][0-9a-f]|7f)", RegexOption.IGNORE_CASE)
private val redirectStatuses = setOf(301, 302, 303, 307, 308)
private const val BROWSER_ISSUER = "CasBrowserIssuer"
private const val HOST_ONLY = "CasHostOnly"

internal fun CasUrl.isCasOrigin(): Boolean =
    isHttps && port == 443 && user == null && password == null &&
        host.length <= 253 && host.all { it.code < 128 } && universityHost.matches(host)

/** 学校有的站点跳转时把地址写成 http。换成 https 再按原来的名单核对，票据不走明文；不是默认端口的返回 null。 */
internal fun CasUrl.upgradedToHttps(): CasUrl? =
    if (protocol == URLProtocol.HTTP && port == 80) casHttpsHost(host) else null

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

/** 带鉴权目标校验的单次请求封装。 */
actual class CasAuthRequest internal constructor(internal val request: CasRequest)

internal actual fun casAuthRequest(request: CasRequest, host: String): CasAuthRequest {
    require(casAtSite(request.url, host)) { "鉴权请求地址无效" }
    return CasAuthRequest(request)
}

/** 共享登录客户端内的同步闸门锁；仅在 IO 线程中调用。 */
internal actual class CasLock actual constructor(@Suppress("UNUSED_PARAMETER") fair: Boolean) {
    private val gate = Mutex()

    internal fun lockWith(client: CasClient?) {
        // runBlocking 被取消时可能在 gate.lock() 返回后才抛异常，必须补解已获得的锁。
        var acquired = false
        try {
            runBlocking(client?.callContext ?: EmptyCoroutineContext) {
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
    runBlocking(client?.callContext ?: EmptyCoroutineContext) { delay(millis) }

internal actual fun casArchitecture(): String = ""

/** Ktor 响应快照，正文在单跳结束前已按上限读入内存。 */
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
internal actual fun CasResponse.casHeaders(name: String): List<String> {
    val values = headers.getAll(name).orEmpty()
    return if (name.equals(HttpHeaders.SetCookie, ignoreCase = true)) values.flatMap(::splitMergedSetCookie) else values
}
internal actual fun CasResponse.casBytes(): ByteArray = content
internal actual fun CasResponse.casClose() = Unit

/** 供后续 PR（如 LMS 流式下载、电子成绩单、提醒守卫、移动教务回调）接入的可选扩展钩子。 */
internal fun interface CasStreamHook {
    suspend fun receive(logical: CasUrl, response: HttpResponse): ByteArray?
}

/** 单个响应的可选流式拦截与额外策略配置，避免底层绑定耦合具体业务模块。 */
internal class CasClientHooks(
    val officialCookieName: (String) -> String? = ::defaultOfficialLoginCookie,
    val isHttpLanding: (CasUrl) -> Boolean = { false },
    val isPdfDownload: (CasRequest, CasUrl) -> Boolean = { _, _ -> false },
    val accessGuard: (() -> Unit)? = null,
)

internal fun officialLoginCookie(host: String): String? = defaultOfficialLoginCookie(host)

private fun defaultOfficialLoginCookie(host: String): String? = when (host) {
    "login.xjtu.edu.cn", "cas.xjtu.edu.cn" -> "TGC"
    WebVpnUrl.INSTITUTION -> "wengine_vpn_ticketwebvpn_xjtu_edu_cn"
    else -> null
}

/** 在 Ktor Cookie 存储之上保留 host-only 语义并维护学校白名单全路径索引。 */
private class CasCookies(
    private val storage: CookiesStorage,
    private val officialCookieName: (String) -> String?,
) : CookiesStorage {
    private data class CookieKey(val name: String, val domain: String, val path: String)

    // 普通 class 而非 data class：每次写入生成唯一实例，供过期清理按引用身份（===）防误删并发刷新。
    private class IndexedCookie(val cookie: Cookie, val maxAgeDeadlineMs: Long?) {
        fun isExpiredAt(nowMs: Long): Boolean {
            val age = cookie.maxAge
            if (age != null) {
                return age <= 0 || maxAgeDeadlineMs != null && maxAgeDeadlineMs <= nowMs
            }
            return cookie.expires != null && cookie.expires!!.timestamp <= nowMs
        }

        fun forExportAt(nowMs: Long): Cookie? {
            if (isExpiredAt(nowMs)) return null
            val deadline = maxAgeDeadlineMs ?: return cookie
            val diffMs = deadline - nowMs
            val rem = if (diffMs >= Long.MAX_VALUE - 999L) {
                Int.MAX_VALUE
            } else {
                ((diffMs + 999L) / 1000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            }
            return if (rem > 0) cookie.copy(maxAge = rem) else null
        }
    }

    private val writeLock = Mutex()
    private val byKey = MutableStateFlow<Map<CookieKey, IndexedCookie>?>(emptyMap())

    override suspend fun addCookie(requestUrl: Url, cookie: Cookie) {
        val host = requestUrl.host.lowercase()
        val domain = cookie.domain?.trim()?.removePrefix(".")?.lowercase()
        if (!domain.isNullOrEmpty() && host != domain && !host.endsWith(".$domain")) return
        var extensions = cookie.extensions - HOST_ONLY - BROWSER_ISSUER
        val hostOnly = domain.isNullOrEmpty()
        if (hostOnly) extensions += HOST_ONLY to host
        // 在 Ktor 补齐默认属性和执行域匹配之前，先记录 HTTPS 签发主机。
        val sessionCookie = currentCoroutineContext()[BrowserSessionCookie]?.cookie
        if (sessionCookie == cookie && requestUrl.isCasOrigin() && cookie.secure &&
            cookie.path?.isBrowserCookiePath() == true && officialCookieName(host) == cookie.name
        ) extensions += BROWSER_ISSUER to host
        val stored = cookie.copy(extensions = extensions)
        writeLock.withLock {
            storage.addCookie(requestUrl, stored)
            if (isSchoolCookieHost(host)) {
                recordSchoolCookie(requestUrl, host, domain, hostOnly, stored)
            }
        }
    }

    private fun recordSchoolCookie(
        requestUrl: Url,
        host: String,
        domain: String?,
        hostOnly: Boolean,
        stored: Cookie,
    ) {
        val effectiveDomain = if (hostOnly) host else domain!!
        val path = stored.path?.takeIf { it.isNotEmpty() } ?: defaultCookiePath(requestUrl.encodedPath)
        val key = CookieKey(stored.name, effectiveDomain, path)
        val nowMs = Clock.System.now().toEpochMilliseconds()
        val normalized = if (stored.path.isNullOrEmpty()) stored.copy(path = path) else stored
        val entry = IndexedCookie(normalized, maxAgeDeadline(stored.maxAge, nowMs))
        val expired = entry.isExpiredAt(nowMs)
        byKey.update { current ->
            if (current == null) null
            else if (expired) current - key
            else current + (key to entry)
        }
    }

    private fun maxAgeDeadline(maxAgeSec: Int?, nowMs: Long): Long? {
        val sec = maxAgeSec?.takeIf { it > 0 }?.toLong() ?: return null
        return if (sec > (Long.MAX_VALUE - nowMs) / 1000L) Long.MAX_VALUE else nowMs + sec * 1000L
    }

    override suspend fun get(requestUrl: Url): List<Cookie> = storage.get(requestUrl).filter {
        val host = it.extensions[HOST_ONLY]
        host == null || requestUrl.host.equals(host, ignoreCase = true)
    }

    /** Returns non-expired cookies matching [allowed] hosts (and optionally subdomains) across ALL paths. */
    suspend fun allForAllowedHosts(
        allowed: Set<String>,
        allowSubdomains: Boolean,
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    ): List<Pair<String, Cookie>> {
        val local = LinkedHashMap<CookieKey, Pair<String, Cookie>>()
        if (!collectIndexedCookies(allowed, allowSubdomains, nowMs, local)) return emptyList()
        mergeStorageCookies(allowed, allowSubdomains, nowMs, local)
        return local.values.toList()
    }

    private fun collectIndexedCookies(
        allowed: Set<String>,
        allowSubdomains: Boolean,
        nowMs: Long,
        local: MutableMap<CookieKey, Pair<String, Cookie>>,
    ): Boolean {
        val snapshot = byKey.value ?: return false
        val expiredEntries = HashMap<CookieKey, IndexedCookie>()
        for ((key, entry) in snapshot) {
            val exportCookie = entry.forExportAt(nowMs)
            if (exportCookie == null) {
                expiredEntries[key] = entry
            } else if (!isCasAuthHost(key.domain) && hostMatchesAllowed(key.domain, allowed, allowSubdomains)) {
                local[key] = key.domain to exportCookie
            }
        }
        if (expiredEntries.isNotEmpty()) {
            byKey.update { current -> current?.filterNot { (k, v) -> expiredEntries[k] === v } }
        }
        return true
    }

    private suspend fun mergeStorageCookies(
        allowed: Set<String>,
        allowSubdomains: Boolean,
        nowMs: Long,
        local: MutableMap<CookieKey, Pair<String, Cookie>>,
    ) {
        for (domain in allowed) {
            for (cookie in storage.get(Url("https://$domain/"))) {
                val resolved = resolveStorageCookie(domain, cookie, allowed, allowSubdomains, nowMs) ?: continue
                if (resolved.first !in local) local[resolved.first] = resolved.second
            }
        }
    }

    private fun resolveStorageCookie(
        domain: String,
        cookie: Cookie,
        allowed: Set<String>,
        allowSubdomains: Boolean,
        nowMs: Long,
    ): Pair<CookieKey, Pair<String, Cookie>>? {
        if (cookie.isExpiredAt(nowMs)) return null
        val hostOnly = cookie.extensions[HOST_ONLY] != null || cookie.domain.isNullOrBlank()
        val effectiveDomain = if (hostOnly) cookie.extensions[HOST_ONLY]?.lowercase() ?: domain
        else cookie.domain!!.trim().removePrefix(".").lowercase()
        if (isCasAuthHost(effectiveDomain) || !hostMatchesAllowed(effectiveDomain, allowed, allowSubdomains)) {
            return null
        }
        val path = cookie.path?.takeIf { it.isNotEmpty() } ?: "/"
        val key = CookieKey(cookie.name, effectiveDomain, path)
        val normalized = if (cookie.path.isNullOrEmpty()) cookie.copy(path = path) else cookie
        val entry = effectiveDomain to normalized
        return key to entry
    }

    override fun close() {
        byKey.value = null
        storage.close()
    }
}

private fun isCasAuthHost(host: String): Boolean = host == XJTULogin.CAS_HOST || host == "cas.xjtu.edu.cn"

private fun hostMatchesAllowed(host: String, allowed: Set<String>, allowSubdomains: Boolean): Boolean =
    host in allowed || allowSubdomains && allowed.any { host.endsWith(".$it") }

internal fun isSchoolCookieHost(raw: String): Boolean {
    val host = raw.trim().lowercase().removeSuffix(".")
    return host.length <= 253 && host.all { it.code < 128 } && universityHost.matches(host)
}

internal fun isSchoolCookieSubdomain(raw: String): Boolean {
    val host = raw.trim().lowercase().removeSuffix(".")
    return host.endsWith(".xjtu.edu.cn") && isSchoolCookieHost(host)
}

private fun Cookie.isExpiredAt(nowMs: Long): Boolean =
    maxAge != null && maxAge!! <= 0 || expires != null && expires!!.timestamp <= nowMs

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

// NSURLSession 会把多条 Set-Cookie 用逗号并成一条。只在「逗号后面紧跟 名字=」处拆开，日期里的逗号不动。
private val mergedCookieBoundary = Regex(""",\s*(?=[^\s;,=]+=)""")

private fun splitMergedSetCookie(raw: String): List<String> = raw.split(mergedCookieBoundary).filter { it.isNotBlank() }

private fun browserSessionCookie(headers: Headers, name: String): Cookie? {
    val raw = headers.getAll(HttpHeaders.SetCookie).orEmpty()
        .flatMap(::splitMergedSetCookie)
        .filter { it.substringBefore('=').trim() == name }
        .singleOrNull() ?: return null
    // Ktor 可能将非法的过期属性吞成 null，这里提前拒绝包含生命周期或分区属性的 Set-Cookie。
    if (',' in raw || hasDisallowedCookieAttr(raw)) return null
    return runCatching { parseServerSetCookieHeader(raw) }.getOrNull()
        ?.takeIf { it.name == name && it.maxAge == null && it.expires == null }
}

private fun hasDisallowedCookieAttr(raw: String): Boolean =
    raw.substringAfter(';', "").split(';').any { part ->
        when (part.substringBefore('=').trim().lowercase()) {
            "expires", "max-age", "partitioned" -> true
            else -> false
        }
    }

private fun String.isBrowserCookiePath(): Boolean =
    startsWith('/') && length <= 1024 && all { it in '!'..'~' && it !in ";,\\\"" }

private fun String.isBrowserCookieValue(): Boolean =
    length in 1..3072 && all { it in '!'..'~' && it !in ";,\\\"" } && !escapedCookieControl.containsMatchIn(this)

/**
 * 同一账号可跨站点复用网关票据，但业务站点和 CAS 自身的 Cookie 仍隔离在各自存储中。
 */
internal class AccountGatewayTickets(storage: CookiesStorage) {
    private val tickets = MutableStateFlow<CookiesStorage?>(storage)
    private val ticketName = defaultOfficialLoginCookie(WebVpnUrl.INSTITUTION)

    /** [local] 存站点自己的 cookie，网关票据存在账号共用的那一份里。 */
    fun siteStorage(local: CookiesStorage = AcceptAllCookiesStorage()): CookiesStorage = object : CookiesStorage {

        override suspend fun addCookie(requestUrl: Url, cookie: Cookie) {
            if (requestUrl.host != WebVpnUrl.INSTITUTION || cookie.name != ticketName) {
                local.addCookie(requestUrl, cookie)
                return
            }
            // 网关反代的业务响应不能为其他站点植入网关票据。
            if (!requestUrl.isCasOrigin() || !WebVpnUrl.isGatewayRoot(requestUrl.encodedPath)) return
            // 网关给票据写明了 Domain，就是它自己的域名
            val ownDomain = cookie.domain.isNullOrEmpty() || cookie.domain.equals(WebVpnUrl.INSTITUTION, ignoreCase = true)
            if (cookie.secure && cookie.path == "/" && ownDomain) {
                tickets.value?.addCookie(requestUrl, cookie)
            } else {
                // 非标准作用域的票据仅留在当前站点存储，不覆盖账号级网关票据。
                local.addCookie(requestUrl, cookie)
            }
        }

        override suspend fun get(requestUrl: Url): List<Cookie> {
            val own = local.get(requestUrl)
            if (requestUrl.host != WebVpnUrl.INSTITUTION || !requestUrl.isCasOrigin() ||
                own.any { it.name == ticketName }
            ) return own
            return own + tickets.value?.get(requestUrl).orEmpty()
        }

        override fun close() = local.close()
    }

    fun close() {
        val active = tickets.value ?: return
        if (tickets.compareAndSet(active, null)) active.close()
    }
}

private data class HopState(
    val current: CasUrl,
    val forwardBody: Boolean,
    val forwardHeaders: Boolean,
)

private sealed interface HopOutcome {
    data class Done(val response: CasResponse) : HopOutcome
    data class Follow(val next: HopState) : HopOutcome
}

/** 单个账号独占一份引擎、Cookie 存储与生命周期，严禁跨账号复用。 */
actual class CasClient internal constructor(
    private val http: HttpClient,
    private val lifetime: Job,
    private val cookies: CookiesStorage,
    private val landing: (CasUrl) -> Boolean = { false },
    private val caller: MutableStateFlow<Job?> = MutableStateFlow(null),
    internal val isolatedOrigins: IsolatedOrigins? = null,
    internal val hooks: CasClientHooks = CasClientHooks(),
) {
    internal fun forSite(isLanding: (CasUrl) -> Boolean) =
        CasClient(http, lifetime, cookies, isLanding, caller, isolatedOrigins, hooks)

    internal fun guardedBy(access: ReminderAccess) =
        withHooks(CasClientHooks(hooks.officialCookieName, hooks.isHttpLanding, hooks.isPdfDownload, access::checkActive))

    internal fun withHooks(newHooks: CasClientHooks) =
        CasClient(http, lifetime, cookies, landing, caller, isolatedOrigins, newHooks)

    internal val callContext: Job get() = caller.value ?: lifetime

    /** 串行化同一会话内的登录流程，并保证子请求失败不会取消外层界面作用域。 */
    internal suspend fun <T> withCasCaller(block: suspend () -> T): T {
        val operation = SupervisorJob(currentCoroutineContext().job)
        if (!caller.compareAndSet(null, operation)) {
            operation.cancel()
            error("同一会话存在并发认证操作")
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

    internal fun singleHopSync(request: CasRequest): CasResponse =
        runBlocking(callContext) { exchange(request, followRedirects = false) }

    internal fun callSync(request: CasRequest): CasResponse =
        runBlocking(callContext) { exchange(request) }

    internal fun saveSessionCookieSync(baseUrl: String, value: String) = runBlocking(callContext) {
        val url = casUrlOrNull(baseUrl)?.takeIf { it.isCasOrigin() } ?: throw IOException("认证会话地址无效")
        val target = cookieTarget(url)
        // 网关 origin 下挂有多个逻辑站点，经网关时把 session Cookie 作用域限制在对应路径前缀。
        val path = if (isolatedOrigins?.throughVpn == true) target.encodedPath else "/"
        cookies.addCookie(
            target,
            Cookie(name = "session", value = value, encoding = CookieEncoding.RAW, path = path, secure = true, httpOnly = true),
        )
    }

    internal fun cookieValueSync(url: String, name: String): String? = runBlocking(callContext) {
        cookies.get(cookieTarget(Url(url))).firstOrNull { it.name == name }?.value
    }

    private fun cookieTarget(url: Url): Url {
        val policy = isolatedOrigins ?: return url
        return policy.wire(url) ?: throw CasOriginRejected()
    }

    /** 前台会话检测只需判断签发票据是否存在，不向外暴露 Cookie 原文。 */
    internal suspend fun hasLoginTicket(raw: String): Boolean = verifiedTickets(raw).isNotEmpty()

    internal suspend fun officialBrowserCookies(raw: String): List<String> =
        verifiedTickets(raw).map { (path, pair) -> "$pair; Path=$path; Secure; HttpOnly; SameSite=Strict" }

    /**
     * Export cookies scoped strictly to a plugin's declared [allowedHosts] (optionally subdomains).
     * Never exports cookies for `login.xjtu.edu.cn` or `cas.xjtu.edu.cn`, never exports `TGC`,
     * and preserves `keepOutOfWebView` checks and cookie attribute sanitization.
     */
    internal suspend fun pluginSiteCookies(
        allowedHosts: Set<String>,
        allowSubdomains: Boolean = true,
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    ): List<Pair<String, String>> {
        val allowed = normalizedAllowedPluginHosts(allowedHosts)
        if (allowed.isEmpty()) return emptyList()
        val entries = (cookies as? CasCookies)?.allForAllowedHosts(allowed, allowSubdomains, nowMs)
            ?: allowed.flatMap { domain ->
                cookies.get(Url("https://$domain/")).map { domain to it }
            }
        val seen = HashSet<Triple<String, String, String>>()
        val installs = mutableListOf<Pair<String, String>>()
        for ((host, cookie) in entries) {
            exportPluginCookie(host, cookie, allowed, allowSubdomains, nowMs, seen)?.let(installs::add)
        }
        lifetime.ensureActive()
        return installs
    }

    private fun normalizedAllowedPluginHosts(allowedHosts: Set<String>): Set<String> = allowedHosts
        .map { it.trim().lowercase().removePrefix(".").removeSuffix(".") }
        .filter { it.isNotEmpty() && !isCasAuthHost(it) && isSchoolCookieHost(it) }
        .toSet()

    private fun exportPluginCookie(
        host: String,
        cookie: Cookie,
        allowed: Set<String>,
        allowSubdomains: Boolean,
        nowMs: Long,
        seen: MutableSet<Triple<String, String, String>>,
    ): Pair<String, String>? {
        if (isCasAuthHost(host) || cookie.name == "TGC") return null
        val hostOnly = cookie.extensions[HOST_ONLY] != null || cookie.domain.isNullOrBlank()
        val rawDomain = if (hostOnly) null else cookie.domain!!.trim().removePrefix(".").lowercase()
        if (rawDomain != null && (isCasAuthHost(rawDomain) || !hostMatchesAllowed(rawDomain, allowed, allowSubdomains))) {
            return null
        }
        if (!hostMatchesAllowed(host, allowed, allowSubdomains) || keepOutOfWebView(cookie.name, rawDomain, host)) {
            return null
        }
        val effectiveDomain = rawDomain ?: host
        val path = cookie.path?.takeIf { it.isNotEmpty() } ?: "/"
        if (!seen.add(Triple(cookie.name, effectiveDomain, path))) return null
        val line = serializeSchoolCookie(cookie, host, nowMs) ?: return null
        return "https://$host/" to line
    }

    private fun serializeSchoolCookie(cookie: Cookie, host: String, nowMs: Long): String? {
        if (cookie.extensions.keys.any { it.equals("partitioned", ignoreCase = true) }) return null
        if (!isValidCookieName(cookie.name)) return null
        val cleanDomain = cleanCookieDomain(cookie)
        if (!isValidCookieScope(cookie, host, cleanDomain)) return null
        if (keepOutOfWebView(cookie.name, cleanDomain, host)) return null
        val path = cookie.path?.takeIf { it.isNotEmpty() } ?: "/"
        if (!path.isBrowserCookiePath() || cookie.isExpiredAt(nowMs)) return null
        val wireValue = encodeCookieValue(cookie.value, cookie.encoding)
        if (!isValidCookieWireValue(wireValue)) return null
        return formatSchoolCookieHeader(cookie, cleanDomain, path, wireValue)
    }

    private fun cleanCookieDomain(cookie: Cookie): String? {
        val hostOnly = cookie.extensions[HOST_ONLY] != null || cookie.domain.isNullOrBlank()
        return if (hostOnly) null else cookie.domain!!.trim().removePrefix(".").lowercase()
    }

    private fun isValidCookieName(name: String): Boolean =
        name.length in 1..256 && name.all { it in '!'..'~' && it !in "()<>@,;:\\\"/[]?={}" }

    private fun isValidCookieWireValue(wireValue: String): Boolean =
        wireValue.length in 1..4096 &&
            wireValue.all { it in '!'..'~' && it !in ";,\\\"" } &&
            !escapedCookieControl.containsMatchIn(wireValue)

    private fun isValidCookieScope(cookie: Cookie, host: String, cleanDomain: String?): Boolean {
        if (cleanDomain != null) {
            return isSchoolCookieHost(cleanDomain) && (host == cleanDomain || host.endsWith(".$cleanDomain"))
        }
        val recordedHost = cookie.extensions[HOST_ONLY]?.lowercase()
        return recordedHost == null || recordedHost == host
    }

    private fun normalizedSameSite(cookie: Cookie): String {
        val raw = cookie.extensions.entries
            .firstOrNull { it.key.equals("SameSite", ignoreCase = true) }
            ?.value?.trim()?.lowercase()
        return when (raw) {
            "strict" -> "Strict"
            "none" -> if (cookie.secure) "None" else "Lax"
            else -> "Lax"
        }
    }

    private fun formatSchoolCookieHeader(
        cookie: Cookie,
        cleanDomain: String?,
        path: String,
        wireValue: String,
    ): String = buildString {
        append(cookie.name).append('=').append(wireValue)
        if (cleanDomain != null) append("; Domain=").append(cleanDomain)
        append("; Path=").append(path)
        if (cookie.maxAge != null) {
            append("; Max-Age=").append(cookie.maxAge)
        } else if (cookie.expires != null) {
            append("; Expires=").append(cookie.expires!!.toHttpDateString())
        }
        if (cookie.secure) append("; Secure")
        if (cookie.httpOnly) append("; HttpOnly")
        append("; SameSite=").append(normalizedSameSite(cookie))
    }

    private suspend fun verifiedTickets(raw: String): Map<String, String> {
        val target = verifiedTarget(raw) ?: return emptyMap()
        val host = target.host.lowercase()
        val name = hooks.officialCookieName(host) ?: return emptyMap()
        val targetPath = target.encodedPath.ifEmpty { "/" }
        val result = cookies.get(target).mapNotNull { matchTicketPair(it, host, name, targetPath) }
        lifetime.ensureActive()
        // 收窄 Domain 后可能出现两条同路径变体，有歧义时直接丢弃。
        return result.groupBy({ it.first }, { it.second }).mapNotNull { (path, values) ->
            values.distinct().singleOrNull()?.let { path to it }
        }.toMap()
    }

    private fun verifiedTarget(raw: String): CasUrl? {
        if (!raw.startsWith("https://", ignoreCase = true) ||
            raw.any { it == '\\' || it.isWhitespace() || it.isISOControl() }
        ) return null
        val target = casUrlOrNull(raw)?.takeIf { it.isCasOrigin() } ?: return null
        val host = target.host.lowercase()
        val authority = raw.drop(8).takeWhile { it !in "/?#" }.lowercase()
        return if (authority == host || authority == "$host:443") target else null
    }

    private fun matchTicketPair(cookie: Cookie, host: String, name: String, targetPath: String): Pair<String, String>? {
        val path = cookie.path ?: return null
        if (cookie.name != name || cookie.extensions[BROWSER_ISSUER] != host || !cookie.secure) return null
        if (cookie.maxAge != null || cookie.expires != null) return null
        if (!path.isBrowserCookiePath() || !cookie.value.isBrowserCookieValue()) return null
        val prefix = if (path.endsWith('/')) path else "$path/"
        if (targetPath != path && !targetPath.startsWith(prefix)) return null
        val wireValue = encodeCookieValue(cookie.value, cookie.encoding)
        if (!wireValue.isBrowserCookieValue()) return null
        return path to "$name=$wireValue"
    }

    internal suspend fun exchange(
        request: CasRequest,
        followRedirects: Boolean = true,
        sameOriginOnly: Boolean = false,
        bodyMethod: HttpMethod = HttpMethod.Post,
        streamHook: CasStreamHook? = null,
    ): CasResponse {
        val policy = isolatedOrigins
        val initial = validateExchange(request, followRedirects, bodyMethod, policy)
        var state = HopState(initial, request.form != null || request.json != null, true)
        val route = mutableListOf<CasUrl>()
        repeat(20) {
            hooks.accessGuard?.invoke()
            val outcome = executeHop(request, state, route, followRedirects, sameOriginOnly, bodyMethod, policy, streamHook)
            when (outcome) {
                is HopOutcome.Done -> return outcome.response
                is HopOutcome.Follow -> state = outcome.next
            }
        }
        throw IOException("认证跳转过多")
    }

    private fun validateExchange(
        request: CasRequest,
        followRedirects: Boolean,
        bodyMethod: HttpMethod,
        policy: IsolatedOrigins?,
    ): CasUrl {
        if (bodyMethod != HttpMethod.Post) {
            require(!followRedirects && request.json != null && request.form == null &&
                (bodyMethod == HttpMethod.Put || bodyMethod == HttpMethod.Patch))
        }
        if (policy != null && request.url.any { it == '\\' || it.isISOControl() }) {
            throw IOException("认证请求地址无效")
        }
        return casUrlOrNull(request.url) ?: throw IOException("认证请求地址无效")
    }

    private suspend fun executeHop(
        request: CasRequest,
        state: HopState,
        route: MutableList<CasUrl>,
        followRedirects: Boolean,
        sameOriginOnly: Boolean,
        bodyMethod: HttpMethod,
        policy: IsolatedOrigins?,
        streamHook: CasStreamHook?,
    ): HopOutcome {
        val target = resolveWire(state.current, policy) ?: throw CasOriginRejected(state.current.toString())
        val logical = resolveLogical(target, policy) ?: throw CasOriginRejected(target.toString())
        route += logical
        if (state.forwardBody && policy != null && !policy.canPost(logical)) throw CasOriginRejected()
        if (landing(logical)) {
            return HopOutcome.Done(CasResponse(logical, 200, byteArrayOf(), Headers.Empty, route, target))
        }
        val response = http.prepareRequest(target) {
            applyHopRequest(request, state, bodyMethod, policy)
        }.execute { raw ->
            buildHopResponse(request, state.forwardBody, logical, target, route, raw, policy, streamHook)
        }
        if (!followRedirects || response.code !in redirectStatuses) return HopOutcome.Done(response)
        return resolveNextHop(response, logical, target, state, sameOriginOnly, policy)
    }

    private fun HttpRequestBuilder.applyHopRequest(
        request: CasRequest,
        state: HopState,
        bodyMethod: HttpMethod,
        policy: IsolatedOrigins?,
    ) {
        if (!state.forwardHeaders || request.headers.keys.none { it.equals(HttpHeaders.UserAgent, true) }) {
            headers.append(HttpHeaders.UserAgent, APP_UA)
        }
        if (state.forwardHeaders) {
            request.headers.forEach { (k, v) ->
                val value = if (policy == null) v else policy.header(k, v)
                if (value != null) headers.append(k, value)
            }
        }
        if (!state.forwardBody) return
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

    private suspend fun buildHopResponse(
        request: CasRequest,
        forwardBody: Boolean,
        logical: CasUrl,
        target: CasUrl,
        route: List<CasUrl>,
        raw: HttpResponse,
        policy: IsolatedOrigins?,
        streamHook: CasStreamHook?,
    ): CasResponse {
        if (streamHook != null && !forwardBody && raw.status == HttpStatusCode.OK) {
            val custom = streamHook.receive(logical, raw)
            if (custom != null) {
                return CasResponse(logical, raw.status.value, custom, raw.headers, route, target)
            }
        }
        val bytes = readBoundedBytes(request, logical, raw, policy)
        val headers = if (policy != null && raw.status.value in 300..399) {
            policy.redirectHeaders(logical, target, raw.headers)
        } else raw.headers
        return CasResponse(logical, raw.status.value, bytes, headers, route, target)
    }

    private suspend fun readBoundedBytes(
        request: CasRequest,
        logical: CasUrl,
        raw: HttpResponse,
        policy: IsolatedOrigins?,
    ): ByteArray {
        val channel = raw.bodyAsChannel()
        val maybePdf = raw.status == HttpStatusCode.OK && hooks.isPdfDownload(request, logical)
        val prefix = if (maybePdf) channel.readRemaining(5).readByteArray() else byteArrayOf()
        val pdf = prefix.hasPdfHeader()
        val limit = if (pdf) TRANSCRIPT_PDF_LIMIT else CAS_RESPONSE_LIMIT
        val content = Buffer()
        content.write(prefix)
        channel.readRemaining(limit + 1 - prefix.size).transferTo(content)
        if (content.size > limit) throw IOException(if (pdf) "PDF 响应过大" else "认证响应过大")
        if (pdf) raw.contentLength()?.let { expected ->
            if (content.size != expected) throw IOException("PDF 下载不完整")
        }
        val bytes = content.readByteArray()
        if (policy?.throughVpn == true && isHtmlResponse(raw) && isWebVpnDeniedBody(bytes)) {
            throw WebVpnDeniedException()
        }
        return bytes
    }

    private fun resolveNextHop(
        response: CasResponse,
        logical: CasUrl,
        target: CasUrl,
        state: HopState,
        sameOriginOnly: Boolean,
        policy: IsolatedOrigins?,
    ): HopOutcome {
        val location = response.headers[HttpHeaders.Location] ?: throw IOException("认证跳转缺少地址")
        if (policy != null && location.any { it == '\\' || it.isISOControl() }) throw CasOriginRejected()
        val resolved = target.casResolve(location) ?: throw CasOriginRejected(location)
        val next = if (policy != null || isTerminalHttpLanding(resolved)) resolved
            else resolved.upgradedToHttps()?.takeIf { it.isCasOrigin() } ?: resolved
        val nextWire = resolveWire(next, policy)
        val nextLogical = nextWire?.let { resolveLogical(it, policy) }
        val sameOrigin = isSameOrigin(nextLogical, logical)
        if (sameOriginOnly && !sameOrigin) return HopOutcome.Done(response)
        // 允许上层钩子识别仅作为终态凭证的 HTTP 回调（不发起明文请求）。
        if (isTerminalHttpLanding(next)) {
            return HopOutcome.Done(CasResponse(next, 200, byteArrayOf(), Headers.Empty))
        }
        if (nextLogical == null) throw CasOriginRejected(next.toString(), IsolatedOrigins.isProxiedPage(next))
        val keepBody = state.forwardBody && (response.code == 307 || response.code == 308)
        if (!sameOrigin && keepBody) throw IOException("认证请求不能跨站重发")
        return HopOutcome.Follow(HopState(next, keepBody, state.forwardHeaders && sameOrigin))
    }

    private fun isTerminalHttpLanding(next: CasUrl): Boolean {
        if (next.protocol != URLProtocol.HTTP || next.port != 80) return false
        return hooks.isHttpLanding(next) && landing(next)
    }

    private fun resolveWire(url: CasUrl, policy: IsolatedOrigins?): CasUrl? =
        if (policy == null) url.takeIf { it.isCasOrigin() } else policy.wire(url)

    private fun resolveLogical(wire: CasUrl, policy: IsolatedOrigins?): CasUrl? =
        if (policy == null) wire else policy.logical(wire)

    private fun isSameOrigin(a: CasUrl?, b: CasUrl): Boolean =
        a != null && a.host.equals(b.host, ignoreCase = true) && a.protocol == b.protocol && a.port == b.port

    private fun isHtmlResponse(raw: HttpResponse): Boolean =
        raw.headers[HttpHeaders.ContentType]?.contains("html", ignoreCase = true) == true

    private fun isWebVpnDeniedBody(bytes: ByteArray): Boolean {
        val peek = bytes.decodeToString(endIndex = minOf(bytes.size, WebVpnDenied.PEEK_BYTES.toInt()))
        return WebVpnDenied.isDeniedPage(peek)
    }

    companion object {
        internal fun create(
            cookies: CookiesStorage = AcceptAllCookiesStorage(),
            engine: HttpClientEngine = toolboxEngine(),
            isolatedOrigins: IsolatedOrigins? = null,
            hooks: CasClientHooks = CasClientHooks(),
        ): CasClient {
            val scopedCookies = CasCookies(cookies, hooks.officialCookieName)
            val client = HttpClient(engine) {
                expectSuccess = false
                followRedirects = false
                install(HttpTimeout) { requestTimeoutMillis = 30_000 }
                install(HttpCookies) { storage = scopedCookies }
            }
            client.receivePipeline.intercept(HttpReceivePipeline.Before) {
                // 在当前响应上下文内记录会话 Cookie 签发证据，供 CasCookies 入库时校验。
                val name = hooks.officialCookieName(subject.call.request.url.host.lowercase())
                val cookie = name?.let { browserSessionCookie(subject.headers, it) }
                if (cookie != null) withContext(BrowserSessionCookie(cookie)) { proceed() }
            }
            client.coroutineContext[Job]?.invokeOnCompletion { engine.close() }
            return CasClient(client, SupervisorJob(), scopedCookies, isolatedOrigins = isolatedOrigins, hooks = hooks)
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

internal actual fun CasResponse.casLandingUrls(): Sequence<CasUrl> = sequence {
    yield(casUrl)
    casHeader(HttpHeaders.Location)?.let(casUrl::casResolve)?.let { yield(it) }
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

/** Ktor 端的快速考勤流水站点会话封装。 */
actual abstract class IclassfaceSite internal constructor(
    internal val call: suspend (CasRequest) -> CasResponse,
)

internal actual suspend fun IclassfaceSite.checkinCall(request: CasRequest): CasResponse =
    call(request)
