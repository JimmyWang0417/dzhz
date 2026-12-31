// l10n-ignore-file
package com.xjtu.toolbox.notification

import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.stringValue
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.brotli.BrotliInterceptor
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val TAG = "XjtuSiteFetcher"

/** client_id 缓存：域名 -> (client_id, 取得时刻)。服务端 Max-Age=86400，这里同样按 1 天过期。 */
private val domainCookies = ConcurrentHashMap<String, Pair<String, Long>>()
private const val CLIENT_ID_TTL_MS = 24 * 60 * 60 * 1000L

private fun cachedClientId(domain: String): String? {
    val (id, at) = domainCookies[domain] ?: return null
    if (System.currentTimeMillis() - at > CLIENT_ID_TTL_MS) {
        domainCookies.remove(domain)
        return null
    }
    return id
}

/**
 * 挑战页解析结果。
 * [requiresHash] 为 true 表示新版页面（给 a/b/operator，需自算 answer 并附 hash）；
 * false 表示旧版（页面直接给 answer）。
 */
private data class WebsiteChallenge(
    val challengeId: String,
    val answer: Int?,
    val requiresHash: Boolean
)

private val CHALLENGE_ID_RE = Regex("""\b(?:var|let|const)?\s*challengeId\s*=\s*['"]([^'"]+)['"]""")
private val CHALLENGE_ANSWER_RE = Regex("""\b(?:var|let|const)?\s*answer\s*=\s*(-?\d+)\b""")
private val CHALLENGE_A_RE = Regex("""\b(?:var|let|const)?\s*a\s*=\s*(-?\d+)\b""")
private val CHALLENGE_B_RE = Regex("""\b(?:var|let|const)?\s*b\s*=\s*(-?\d+)\b""")
private val CHALLENGE_OP_RE = Regex("""\b(?:var|let|const)?\s*operator\s*=\s*['"]([+\-*])['"]""")

/**
 * 复现挑战页里的 simpleHash：`hash = ((hash << 5) - hash) + charCode`，即 hash*31+c，
 * 每轮按 JS 位运算截断为 32 位有符号，最后取绝对值。
 * Kotlin 的 Int 本身就是 32 位有符号，溢出行为与 JS 的 `hash & hash` 一致，直接算即可。
 * Kotlin String 按 UTF-16 code unit 遍历，与 JS charCodeAt 语义相同。
 */
internal fun javascriptSimpleHash(value: String): Long {
    var hash = 0
    for (c in value) hash = hash * 31 + c.code
    return kotlin.math.abs(hash.toLong())
}

/** 从挑战页 HTML 中解析挑战参数；不是挑战页则返回 null。 */
private fun extractChallenge(html: String): WebsiteChallenge? {
    if (html.isEmpty()) return null
    val scripts = Jsoup.parse(html).select("script").map { it.data() }.filter { it.isNotBlank() }
    for (script in scripts) {
        val id = CHALLENGE_ID_RE.find(script)?.groupValues?.get(1) ?: continue

        // 新版：页面给算式，自己算。只允许 + - * 三种，不执行站点返回的 JS。
        val a = CHALLENGE_A_RE.find(script)?.groupValues?.get(1)?.toIntOrNull()
        val b = CHALLENGE_B_RE.find(script)?.groupValues?.get(1)?.toIntOrNull()
        val op = CHALLENGE_OP_RE.find(script)?.groupValues?.get(1)
        if (a != null && b != null && op != null) {
            val answer = when (op) {
                "+" -> a + b
                "-" -> a - b
                else -> a * b
            }
            return WebsiteChallenge(id, answer, requiresHash = true)
        }

        // 旧版：answer 可能在另一个 script 标签里，所以要扫全部脚本。
        for (candidate in scripts) {
            val ans = CHALLENGE_ANSWER_RE.find(candidate)?.groupValues?.get(1)?.toIntOrNull()
            if (ans != null) return WebsiteChallenge(id, ans, requiresHash = false)
        }
        return WebsiteChallenge(id, null, requiresHash = false)
    }
    return null
}

private fun buildChallengeBody(challenge: WebsiteChallenge): String {
    val answer = challenge.answer
    return if (challenge.requiresHash) {
        val hash = javascriptSimpleHash("${challenge.challengeId}$answer${NOTICE_USER_AGENT.take(10)}")
        """{"challenge_id":"${challenge.challengeId}","answer":$answer,""" +
            """"browser_info":{"userAgent":"$NOTICE_USER_AGENT","language":"zh-CN","platform":"Win32",""" +
            """"screen":{"width":1920,"height":1080,"colorDepth":24},""" +
            """"timezoneOffset":-480,"hasTouchEvents":false},"hash":$hash}"""
    } else {
        """{"challenge_id":"${challenge.challengeId}","answer":$answer,""" +
            """"browser_info":{"cookieEnabled":true,"deviceMemory":8,"hardwareConcurrency":4,""" +
            """"language":"zh-CN","platform":"Win32","timezone":"Asia/Shanghai","userAgent":"$NOTICE_USER_AGENT"}}"""
    }
}

/** 域名级别失败缓存：记录 DNS/连接超时失败的域名及失败时间戳，避免重复尝试 */
private val failedDomains = ConcurrentHashMap<String, Long>()
private const val DOMAIN_FAILURE_TTL_MS = 5 * 60 * 1000L // 5 分钟内不重试失败域名

internal fun isDomainFailed(domain: String): Boolean {
    val failedAt = failedDomains[domain] ?: return false
    if (System.currentTimeMillis() - failedAt > DOMAIN_FAILURE_TTL_MS) {
        failedDomains.remove(domain)
        return false
    }
    return true
}

/** 重试前调用：刚记下的失败不算数，重新连一次。 */
internal fun forgetDomainFailure(domain: String) {
    failedDomains.remove(domain)
}

private fun markDomainFailed(domain: String) {
    failedDomains[domain] = System.currentTimeMillis()
}

/** GET 一次目标页，带上已缓存的 client_id。404/5xx 抛异常，DNS/超时标记域名失败。 */
private fun getPage(client: OkHttpClient, url: String, domain: String): String {
    val reqBuilder = Request.Builder()
        .url(url)
        .header("User-Agent", NOTICE_USER_AGENT)
    cachedClientId(domain)?.let { reqBuilder.header("Cookie", "client_id=$it") }

    val response = try {
        client.newCall(reqBuilder.build()).execute()
    } catch (e: Exception) {
        if (e is java.net.UnknownHostException || e is java.net.SocketTimeoutException ||
            e is java.net.ConnectException) {
            markDomainFailed(domain)
        }
        throw e
    }
    response.use {
        if (it.code == 404 || it.code >= 500) {
            throw IOException("HTTP ${it.code} for $url")
        }
        return it.body.string()
    }
}

/**
 * 提交一次动态挑战，成功返回 client_id。
 * 服务端偶发返回 `{"success":false,"message":"Invalid challenge"}`（浏览器里也会遇到，刷新即可），
 * 所以调用方需要重试。
 */
private fun solveChallenge(client: OkHttpClient, url: String, challenge: WebsiteChallenge): String? {
    val baseUri = URI(url).let { "${it.scheme}://${it.host}" }
    val req = Request.Builder()
        .url("$baseUri/dynamic_challenge")
        .post(buildChallengeBody(challenge).toRequestBody("application/json; charset=utf-8".toMediaType()))
        .header("User-Agent", NOTICE_USER_AGENT)
        .header("Referer", url)
        .header("X-Requested-With", "XMLHttpRequest")
        .build()

    val body = client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
            Log.w(TAG, "challenge HTTP ${resp.code} for $url")
            return null
        }
        resp.body.string()
    }

    val json = try {
        body.safeParseJsonObject()
    } catch (_: Exception) {
        Log.w(TAG, "challenge response not JSON for $url")
        return null
    }
    if (json.get("success")?.booleanValue != true) {
        Log.w(TAG, "challenge rejected for $url: ${json.get("message")?.stringValue}")
        return null
    }
    return json.get("client_id")?.stringValue?.takeIf { it.isNotBlank() }
}

/** 人机验证没过。验证按域名放行，所以同一站别的页面这时也取不到。 */
internal class SiteChallengeException(message: String) : NoticeSiteBlocked(message)

/**
 * 取站群里的一个页面，必要时通过站点的人机验证；过不去就抛 [SiteChallengeException]，验证页不能当成正文交出去。
 *
 * 兼容两版挑战页：旧版直接给 `answer`；新版给 `a`/`b`/`operator` 要自己算，并附 `hash`
 * 与新结构的 `browser_info`。通过后 `client_id` 按域名缓存 1 天，后续请求直接带上。
 */
internal fun fetchSitePage(client: OkHttpClient, url: String): String {
    val domain = URI(url).host

    if (isDomainFailed(domain)) {
        throw java.net.UnknownHostException("Domain $domain is cached as failed")
    }

    var html = getPage(client, url, domain)
    if (!isChallenge(html)) return html

    // 缓存的 client_id 已失效（否则不会再收到挑战页），清掉避免后续复用
    domainCookies.remove(domain)

    // 服务端偶发 Invalid challenge，重试一轮；每轮都要重新取页面，challengeId 是一次性的
    repeat(2) { attempt ->
        if (attempt > 0) {
            html = getPage(client, url, domain)
            if (!isChallenge(html)) return html
        }

        val challenge = extractChallenge(html)
        if (challenge?.answer == null) throw SiteChallengeException("challenge page not recognized for $url")

        val clientId = solveChallenge(client, url, challenge)
        if (clientId != null) {
            domainCookies[domain] = clientId to System.currentTimeMillis()
            html = getPage(client, url, domain)
            if (!isChallenge(html)) return html
        }
    }

    throw SiteChallengeException("challenge failed after retry for $url")
}

private fun isChallenge(html: String) = "dynamic_challenge" in html

/** 全进程一份，见 [HttpClients]。后台通知检查每轮都会 new 一个 NotificationApi。 */
internal val siteClient: OkHttpClient by lazy {
    HttpClients.base.newBuilder()
        .addInterceptor(BrotliInterceptor)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
}

/**
 * 学校站群（博达 CMS）上的非通知页面也挂着同一套人机验证，例如教务处校历页。
 * 复用这里的挑战求解和按域名缓存的 client_id，别在别处再实现一遍。
 *
 * public：`:app` 的 `SchoolCalendarImageApi` 在用它。
 */
object XjtuSiteFetcher {
    fun page(url: String): String = fetchSitePage(siteClient, url)

    /** 下载站内文件（图片等）。先取过 [page] 的话会带上已通过验证的 client_id。 */
    fun bytes(url: String, referer: String? = null): ByteArray {
        val domain = URI(url).host
        val builder = Request.Builder().url(url).header("User-Agent", NOTICE_USER_AGENT)
        referer?.let { builder.header("Referer", it) }
        cachedClientId(domain)?.let { builder.header("Cookie", "client_id=$it") }
        siteClient.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} for $url")
            return resp.body.bytes()
        }
    }
}
