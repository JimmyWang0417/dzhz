@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.xjtu.toolbox.web

import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpHeaders
import com.xjtu.toolbox.core.net.createToolboxClient
import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlin.time.TimeSource

/** :web 的数据入口。 */

/** 同源基址：留空 ⇒ 页面请求 `/api/...`，由 webpack dev-server（开发）/ nginx（生产）同源反代到`127.0.0.1:3099`。 */
const val API_BASE: String = ""

/** 直连基址：只用来在自检屏上当场证明 CORS 真的会说 no。 */
const val DIRECT_BASE: String = "http://127.0.0.1:3099"

/** 当前页面的 query string（深链与自检屏用），给无头浏览器截图也靠它。 */
@JsFun("() => window.location.search")
external fun browserSearch(): String

/**
 * 外链协议校验：仅放行 `http://` / `https://`，拒绝 `javascript:`、`data:` 等危险协议或控制字符。
 */
internal fun sanitizeExternalUrl(url: String): String? {
    val trimmed = url.trim()
    if (trimmed.isEmpty() || trimmed.any { it.code < 0x20 || it.code == 0x7F }) return null
    val lower = trimmed.lowercase()
    return if (lower.startsWith("https://") || lower.startsWith("http://")) trimmed else null
}

@JsFun("() => window.location.origin")
private external fun browserOrigin(): String

/**
 * 同源绝对路径（`/api/...`）补成完整地址。serve 的基址是空串，它给的代跳地址都是这种写法；
 * 外链校验只放行 http(s)，不补的话「去支付」这类按钮点了没反应（#1013）。协议相对的 `//host` 不动。
 */
internal fun absoluteSameOrigin(url: String, origin: String): String {
    val trimmed = url.trim()
    return if (trimmed.startsWith("/") && !trimmed.startsWith("//")) origin.trimEnd('/') + trimmed else trimmed
}

/** 在新标签页打开 serve 自己的页面（同源相对路径也认）。 */
fun openSameOriginInNewTab(url: String) {
    openInNewTab(absoluteSameOrigin(url, browserOrigin()))
}

@JsFun("(url) => { window.open(url, '_blank', 'noopener'); }")
private external fun openInNewTabRaw(url: String)

@JsFun("(url) => { window.location.assign(url); }")
private external fun navigateSameTabRaw(url: String)

/** 在新标签页打开一个外链（仅放行 http/https）。 */
fun openInNewTab(url: String) {
    sanitizeExternalUrl(url)?.let(::openInNewTabRaw)
}

/** 在当前标签页导航到一个外链（仅放行 http/https）。 */
fun navigateSameTab(url: String) {
    sanitizeExternalUrl(url)?.let(::navigateSameTabRaw)
}

/** `?route=<id>` 的值（URL 解码过；没写或为空返回 null）。 */
fun browserRouteParam(): String? = browserSearchParam("route")

/** `?<name>=<value>` 的值（URL 解码过；没写或为空返回 null）。 */
fun browserSearchParam(name: String): String? {
    val raw = browserSearch().removePrefix("?").split('&')
        .firstOrNull { it.substringBefore('=') == name }
        ?.substringAfter('=', missingDelimiterValue = "")
        ?: return null
    if (raw.isEmpty()) return null
    return decodeUrlComponentOrNull(raw) ?: raw
}

/** 复用 :core 的客户端工厂。 */
fun toolboxWebClient(token: ServeTokenHolder = serveToken): HttpClient =
    createToolboxClient().config {
        // 访问令牌只给自己这台 serve：社区等请求直接去第三方站点，不带它
        install(serveTokenPlugin(token))
        install(serveActivityPlugin(serveActivity) { browserOrigin() })
        HttpResponseValidator {
            validateResponse { response ->
                if (response.status == HttpStatusCode.Unauthorized &&
                    isSessionGuardedPath(response.call.request.url.encodedPath)
                ) {
                    WebAuthEvents.onUnauthorized?.invoke()
                }
            }
        }
    }

private fun serveTokenPlugin(holder: ServeTokenHolder) = createClientPlugin("ServeToken") {
    onRequest { request, _ ->
        val token = holder.token ?: return@onRequest
        if (isServeOrigin(request.url.buildString(), kotlinx.browser.window.location.origin)) {
            request.headers[HttpHeaders.Authorization] = "Bearer $token"
        }
    }
}

/** [url] 是不是发给 [origin] 这个站点的；相对地址算是。 */
internal fun isServeOrigin(url: String, origin: String): Boolean =
    !url.contains("://") || url == origin || url.startsWith("$origin/") || url.startsWith("$origin?")

/** 业务接口回 401 时通知页面根部跳登录页；会话接口和探测接口自己处理 401，不算在内。 */
object WebAuthEvents {
    var onUnauthorized: (() -> Unit)? = null
}

internal fun isSessionGuardedPath(path: String): Boolean =
    path.startsWith("/api/") && !path.startsWith("/api/session") && path != "/api/status"

data class ProbeResult(
    val label: String,
    val url: String,
    val ok: Boolean,
    val detail: String,
    val ms: Long,
)

suspend fun probe(client: HttpClient, label: String, url: String): ProbeResult {
    val mark = TimeSource.Monotonic.markNow()
    return try {
        val resp = client.get(url)
        val text = resp.bodyAsText()
        ProbeResult(label, url, true, "HTTP ${resp.status.value} · ${text.take(90)}", mark.elapsedNow().inWholeMilliseconds)
    } catch (e: Throwable) {
        // CORS 失败在 fetch 这一层就抛了，拿不到 HTTP 状态 —— 这本身就是「跨源不可用」的证据
        ProbeResult(label, url, false, e.message?.take(160) ?: e.toString(), mark.elapsedNow().inWholeMilliseconds)
    }
}
