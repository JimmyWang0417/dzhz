package com.xjtu.toolbox.desktop.web

import com.xjtu.toolbox.util.toHex
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors

/** 一份会随请求生成的内容。 */
internal class LoopbackBody(val bytes: ByteArray, val contentType: String) {
    constructor(text: String, contentType: String) : this(text.toByteArray(Charsets.UTF_8), contentType)
}

/**
 * 本机回环页：只绑 127.0.0.1 的随机端口，把一个页面（及它的几份资源）交给独立浏览器窗口显示。
 *
 * 防线：
 * - 路径第一段是每次随机的 256 位 token，对不上一律 404（别的本机进程猜不到）；
 * - `Host` 头必须正是 `127.0.0.1:端口`，否则 403（防 DNS rebinding）；
 * - 只有 [resources] 里列出的相对路径存在，路径穿越（`..`、反斜杠、编码绕过）一律 404；
 * - 不发任何 CORS 头；所有响应带 CSP、`nosniff`、`no-referrer`、`no-store`；
 * - 页面回传（[bridge]）只收 POST、正文不超过 [MAX_BODY] 字节。
 *
 * @param resources 白名单：相对路径（入口页是空串）→ 现取的内容；参数是本次响应的 CSP nonce 与查询串
 * @param bridge 页面回传：`POST <token>/_bridge/<name>`，参数是正文、返回值是响应文本
 * @param csp 由 nonce 给出 `Content-Security-Policy` 头的内容
 */
internal class LoopbackPage(
    private val resources: Map<String, (nonce: String, query: String) -> LoopbackBody?>,
    private val bridge: Map<String, (body: String) -> String> = emptyMap(),
    private val csp: (nonce: String) -> String,
) : AutoCloseable {

    private val random = SecureRandom()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "loopback-page").apply { isDaemon = true } }
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0), 0)

    /** 256 位随机，十六进制。 */
    val token: String = ByteArray(32).also(random::nextBytes).toHex()
    val port: Int get() = server.address.port

    /** 浏览器要打开的地址（入口页）。[query] 形如 `dark=1`。 */
    fun url(query: String = ""): String = "http://127.0.0.1:$port/$token/" + if (query.isEmpty()) "" else "?$query"

    fun start(): LoopbackPage {
        server.createContext("/") { ex -> ex.use { runCatching { serve(it) }.onFailure { _ -> reply(it, 500, "Internal Error") } } }
        server.executor = pool
        server.start()
        return this
    }

    override fun close() {
        // stop(0)：立刻断开监听，离开页面时不该卡住 UI
        runCatching { server.stop(0) }
        pool.shutdownNow()
    }

    private fun serve(ex: HttpExchange) {
        // 先验 Host：任何别的主机名（包括重绑定过来的域名）都不给看内容
        if (ex.requestHeaders.getFirst("Host") != "127.0.0.1:$port") return reply(ex, 403, "Forbidden")

        val uri = ex.requestURI
        val prefix = "/$token/"
        val path = uri.rawPath.orEmpty()
        if (!tokenMatches(path, prefix)) return reply(ex, 404, "Not Found")
        val rel = decode(path.substring(prefix.length)) ?: return reply(ex, 404, "Not Found")

        if (rel.startsWith(BRIDGE_PREFIX)) {
            val handler = bridge[rel.removePrefix(BRIDGE_PREFIX)] ?: return reply(ex, 404, "Not Found")
            if (ex.requestMethod != "POST") return reply(ex, 405, "Method Not Allowed")
            val declared = ex.requestHeaders.getFirst("Content-Length")?.toLongOrNull()
            // 声明超限直接拒；没有 Content-Length（chunked）就按实际读到的长度判
            if (declared != null && (declared < 0 || declared > MAX_BODY)) return reply(ex, 413, "Payload Too Large")
            val bytes = ex.requestBody.readNBytes(MAX_BODY + 1)
            if (bytes.size > MAX_BODY) return reply(ex, 413, "Payload Too Large")
            val body = bytes.toString(Charsets.UTF_8)
            return reply(ex, 200, null, LoopbackBody(handler(body), "text/plain; charset=utf-8"))
        }

        val resource = resources[rel] ?: return reply(ex, 404, "Not Found")
        if (ex.requestMethod != "GET") return reply(ex, 405, "Method Not Allowed")
        val nonce = Base64.getEncoder().withoutPadding().encodeToString(ByteArray(16).also(random::nextBytes))
        val body = resource(nonce, uri.rawQuery.orEmpty()) ?: return reply(ex, 404, "Not Found")
        reply(ex, 200, null, body, nonce)
    }

    /** 固定时间比较：不从响应时间里漏出 token 的前缀。 */
    private fun tokenMatches(path: String, prefix: String): Boolean {
        if (path.length < prefix.length) return false
        return MessageDigest.isEqual(
            path.substring(0, prefix.length).toByteArray(Charsets.UTF_8),
            prefix.toByteArray(Charsets.UTF_8),
        )
    }

    /** 百分号解码一次；含反斜杠、`..` 段、NUL 的都当不存在。 */
    private fun decode(raw: String): String? {
        val s = runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return null
        if ('\\' in s || '\u0000' in s || s.startsWith("/")) return null
        if (s.split('/').any { it == ".." || it == "." }) return null
        return s
    }

    /** [text] 非空时当作纯文本错误体；成功响应给 [body]。 */
    private fun reply(ex: HttpExchange, status: Int, text: String?, body: LoopbackBody? = null, nonce: String = "") {
        val payload = body ?: LoopbackBody(text.orEmpty(), "text/plain; charset=utf-8")
        val h = ex.responseHeaders
        h.set("Content-Type", payload.contentType)
        h.set("Content-Security-Policy", csp(nonce))
        h.set("X-Content-Type-Options", "nosniff")
        h.set("Referrer-Policy", "no-referrer")
        h.set("Cache-Control", "no-store")
        ex.sendResponseHeaders(status, if (payload.bytes.isEmpty()) -1 else payload.bytes.size.toLong())
        if (payload.bytes.isNotEmpty()) ex.responseBody.use { it.write(payload.bytes) }
    }

    companion object {
        const val MAX_BODY = 8 * 1024
        private const val BRIDGE_PREFIX = "_bridge/"
    }
}
