// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.network.HttpClients
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.brotli.BrotliInterceptor
import okhttp3.java.net.cookiejar.JavaNetCookieJar
import okio.BufferedSink
import java.net.CookieManager
import java.net.CookiePolicy

// JVM 与 Android 保留既有 OkHttp 接口和拦截器；仅 Native 端替换底层 IO。
actual typealias CasClient = OkHttpClient
actual typealias CasAuthRequest = Request
actual typealias CasCookieJar = CookieJar
actual typealias CasResponse = Response
actual typealias CasUrl = HttpUrl
internal actual typealias CasLock = java.util.concurrent.locks.ReentrantLock

internal actual fun CasLock.lock(@Suppress("UNUSED_PARAMETER") client: CasClient?) = lock()
internal actual fun casPause(millis: Long, @Suppress("UNUSED_PARAMETER") client: CasClient?) {
    try {
        Thread.sleep(millis)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw java.io.IOException("登录请求等待被取消", e)
    }
}

internal actual fun casArchitecture(): String = System.getProperty("os.arch").orEmpty()
internal actual fun casUrlEncoded(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")
internal actual fun casService(url: String): String = java.net.URLDecoder.decode(
    java.net.URI(url).query?.split("&")?.find { it.startsWith("service=") }?.substringAfter("service=") ?: "", "UTF-8"
)
internal actual fun casUrlOrNull(url: String): CasUrl? = url.toHttpUrlOrNull()
internal actual fun casPlainUrl(url: CasUrl): CasUrl =
    com.xjtu.toolbox.webvpn.WebVpnUtil.getOriginalUrl(url.toString())?.toHttpUrlOrNull() ?: url
internal actual fun casAtSite(url: String, host: String): Boolean =
    com.xjtu.toolbox.webvpn.WebVpnUtil.isAtTargetSite(url, host)
internal actual val CasUrl.isHttps: Boolean get() = scheme == "https"
internal actual val CasResponse.casUrl: CasUrl get() = request.url
internal actual fun CasResponse.casResponseUrl(): CasUrl = casUrl
internal actual fun CasResponse.casText(): String = body.string()
internal actual fun CasResponse.casHeader(name: String): String? = header(name)
internal actual fun CasResponse.casHeaders(name: String): List<String> = headers.values(name)
internal actual fun CasResponse.casBytes(): ByteArray = body.bytes()
internal actual fun CasResponse.casClose() = close()

internal actual fun CasClient.casCookieValue(url: String, name: String): String? =
    (cookieJar as? com.xjtu.toolbox.network.PersistentCookieJar)?.findCookieByName(name)?.value
        ?: cookieJar.loadForRequest(checkNotNull(casUrlOrNull(url))).find { it.name == name }?.value
internal actual val CasUrl.casEncodedPath: String get() = encodedPath
internal actual fun CasUrl.casParameter(key: String): String? = queryParameter(key)
internal actual fun CasUrl.casLastParameter(key: String): String? = queryParameterValues(key).lastOrNull()

internal actual fun CasClient.casCall(request: CasRequest): CasResponse = casCall(request.toOkHttpRequest())
internal actual fun CasClient.casCall(request: CasAuthRequest): CasResponse = newCall(request).execute()

@Suppress("UNUSED_PARAMETER")
internal actual fun casAuthRequest(request: CasRequest, host: String): CasAuthRequest = request.toOkHttpRequest()

/**
 * 已知查询保留原有续登。提交只执行一次，禁用连接重试、自动跳转和鉴权重放。
 *
 * [replayOnExpired]：提交被登录拦下（学校没有执行）时，重登后补发一次。只给重复一次结果也一样的，如取消、签到。
 * 途中切了账号就不补发：提交总是记着发起时的账号。
 */
internal suspend fun SiteSession.executeBusinessRequest(
    request: CasRequest,
    readOnly: Boolean,
    accountEpoch: Long? = null,
    replayOnExpired: Boolean = readOnly,
): CasResponse = executeWithReAuth(
    request.toOkHttpRequest(oneShot = !readOnly),
    followRedirects = readOnly,
    replayOnAuthFailure = replayOnExpired,
    accountEpoch = accountEpoch ?: com.xjtu.toolbox.account.AccountContext.switchEpoch.takeIf { !readOnly },
)

/** 写请求不跟随跳转，仍须从 Location 识别登录失效。 */
internal fun CasResponse.redirectsToLogin(siteLogin: (CasUrl) -> Boolean = { false }): Boolean {
    if (!isRedirect) return false
    val target = header("Location")?.let(casUrl::resolve) ?: return false
    // 去统一认证或开放平台的都是要重新登录，不管是哪个入口（智慧社区走的就是 OAuth，不是 /cas/login）
    return XJTULogin.casPath(target) != null || casPlainUrl(target).host == CampusOAuth.HOST || com.xjtu.toolbox.webvpn.WebVpnUtil.isLoginLanding(target) ||
        siteLogin(target)
}

internal fun CasRequest.toOkHttpRequest(oneShot: Boolean = false): Request {
    val builder = Request.Builder().url(url)
    for ((name, value) in headers) builder.header(name, value)
    form?.let { fields ->
        val body = FormBody.Builder().apply { for ((name, value) in fields) add(name, value) }.build()
        builder.post(if (oneShot) OneShotBody(body) else body)
    }
    json?.let {
        val body = it.toRequestBody((headers["Content-Type"] ?: "application/json").toMediaType())
        builder.post(if (oneShot) OneShotBody(body) else body)
    }
    return builder.build()
}

internal class OneShotBody(private val body: RequestBody) : RequestBody() {
    override fun contentType() = body.contentType()
    override fun contentLength() = body.contentLength()
    override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    override fun isOneShot() = true
}

internal actual fun CasClient.casSaveSessionCookie(baseUrl: String, value: String) {
    val url = checkNotNull(casUrlOrNull(baseUrl))
    val cookie = Cookie.Builder().hostOnlyDomain(url.host).path("/").name("session")
        .value(value).secure().httpOnly().build()
    cookieJar.saveFromResponse(url, listOf(cookie))
}

private class LandingReached(val url: HttpUrl) : java.net.ProtocolException("login landing reached")

internal actual fun casClient(
    existingClient: CasClient?,
    cookieJar: CasCookieJar?,
    requireHttpsCredentials: Boolean,
    isLanding: (CasUrl) -> Boolean,
): CasClient {
    // Cookie 管理器（internal 供应用内浏览器同步 cookies 到 WebView）
    // 如果提供了自定义 CookieJar（如 PersistentCookieJar），则 cookieManager 仅作为兼容保留
    val cookieManager = CookieManager().apply {
        setCookiePolicy(CookiePolicy.ACCEPT_ALL)
    }

    // OkHttp 客户端（带 Cookie 管理和重定向）
    return run {
        val base = existingClient ?: HttpClients.base.newBuilder()
            .addInterceptor(BrotliInterceptor)
            .cookieJar(cookieJar ?: JavaNetCookieJar(cookieManager))
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        if (!requireHttpsCredentials) base else
            // requireHttpsCredentials 时不只校验落点：凭据 POST 自身的 307/308 降级跳转会保留请求体，
            // 落到 http 就是明文。网络拦截器逐跳生效，任何明文跳转在发送前直接失败（CodeRabbit 七轮）。
            base.newBuilder()
                .addNetworkInterceptor { chain ->
                    val url = chain.request().url
                    if (!url.isHttps) {
                        throw java.io.IOException("credentials flow refuses cleartext hop: ${url.host}")
                    }
                    chain.proceed(chain.request())
                }
                .build()
    }.let { c ->
        // 落地页短路：子类认得出「凭证已经在这一跳的网址里」（[isLanding]）时不再真的去加载那一页，
        // 当作一个空白的 200 交回，response.request.url 就是这条带凭证的网址，postLogin 照常从里面读。
        // 网络拦截器逐跳检查、抛出；外层应用拦截器接住转成响应（网络拦截器自己不能不调 proceed）。
        // 抛的是 ProtocolException 子类：OkHttp 不会把它当可恢复的错去换路由重试。
        c.newBuilder()
            .addInterceptor { chain ->
                try {
                    chain.proceed(chain.request())
                } catch (e: LandingReached) {
                    Response.Builder()
                        .request(chain.request().newBuilder().url(e.url).build())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("".toResponseBody(null))
                        .build()
                }
            }
            .addNetworkInterceptor { chain ->
                val url = chain.request().url
                if (isLanding(url)) {
                    throw LandingReached(url)
                }
                chain.proceed(chain.request())
            }
            .build()
    }
}

actual typealias IclassfaceSite = SiteSession

internal actual suspend fun IclassfaceSite.checkinCall(request: CasRequest): CasResponse =
    executeWithReAuth(request.toOkHttpRequest())

typealias SsProfileSite = SiteSession

internal suspend fun SsProfileSite.profileCall(request: CasRequest): CasResponse {
    val transport = if (request.form == null) client else
        client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    return transport.casCall(request)
}

internal actual fun CasResponse.casLandingUrls(): Sequence<CasUrl> =
    generateSequence(this) { it.priorResponse }.flatMap {
        listOfNotNull(it.request.url, it.header("Location")?.let(it.request.url::resolve))
    }

internal actual fun CasResponse.casRoute(): List<CasUrl> =
    generateSequence(this) { it.priorResponse }.map { it.request.url }.toList().reversed()
private fun String.redactTicket(): String = replace(Regex("""(ticket=)[^&#\s]+"""), "$1…")

internal actual fun CasResponse.logErrorChain(tag: String, loginUrl: String) {
    val chain = generateSequence(this) { it.priorResponse }.toList().reversed()
    com.xjtu.toolbox.platform.Log.w(tag, "init: HTTP $code for loginUrl=$loginUrl")
    chain.forEachIndexed { i, r ->
        val raw = r.request.url.toString()
        val plain = com.xjtu.toolbox.webvpn.WebVpnUtil.getOriginalUrl(raw) ?: raw
        com.xjtu.toolbox.platform.Log.w(tag, "  hop$i ${r.code} $plain")
        r.header("Location")?.let {
            com.xjtu.toolbox.platform.Log.w(tag, "  hop$i Location: ${it.redactTicket()}")
        }
        r.headers("Set-Cookie").takeIf { it.isNotEmpty() }?.let { list ->
            com.xjtu.toolbox.platform.Log.w(tag, "  hop$i Set-Cookie names: ${list.joinToString { it.substringBefore('=') }}")
        }
        if (i == chain.lastIndex) {
            com.xjtu.toolbox.platform.Log.w(tag, "  hop$i rawUrl: ${raw.redactTicket()}")
        }
    }
}
internal actual fun CasUrl.casResolve(location: String): CasUrl? = resolve(location)
internal actual fun CasUrl.casHttpsHost(host: String): CasUrl = newBuilder().scheme("https").host(host).port(443).build()
internal actual fun CasUrl.casSetParameter(key: String, value: String): CasUrl = newBuilder().setQueryParameter(key, value).build()
internal actual fun CasClient.casSingleHop(request: CasRequest): CasResponse =
    newBuilder().followRedirects(false).followSslRedirects(false).build()
        .newCall(request.toOkHttpRequest(oneShot = request.json != null)).execute()
