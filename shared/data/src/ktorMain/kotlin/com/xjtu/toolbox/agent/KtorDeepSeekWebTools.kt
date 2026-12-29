// l10n-ignore-file
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.collapseWhitespace
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.stringValue
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.URLProtocol
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parseUrl
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Pure-KMP Ktor implementation of `web_search` / `web_fetch` against DeepSeek's Search / Fetch API
 * (`/v1/tools/search`, `/v1/tools/fetch`), matching `DeepSeekWebTools` in `jvmAndAndroidMain`.
 *
 * @param localFetch Platform-local article reader (e.g. [KtorWechatSearch.readArticle]). Returns `null` to fall through to DeepSeek.
 */
class KtorDeepSeekWebTools(
    private val apiKey: String,
    private val localFetch: (suspend (url: String) -> String?)? = null,
    private val baseUrl: String = AgentConfig.DEEPSEEK_BASE_URL,
    private val client: HttpClient = defaultClient,
    private val current: () -> Boolean = { true },
) : AgentTools {

    override val toolDefinitions: String by lazy {
        JsonArray(
            listOf(
                tool(
                    "web_search",
                    "联网搜索，返回标题、URL、来源、日期、摘要。",
                    params(
                        "query" to prop(
                            "string",
                            "关键词，最长 128 字。支持 site:（多个用 OR）、-site:、\"精确短语\"、-排除词、after:/before:（年或日期）。学校官网是 xjtu.edu.cn。",
                        ),
                        "limit" to prop("integer", "条数，默认 8，上限 $MAX_RESULTS。"),
                        required = listOf("query"),
                    ),
                ),
                tool(
                    "web_fetch",
                    "读取网页正文，转 Markdown，约一万字。",
                    params("url" to prop("string", "http(s) URL。"), required = listOf("url")),
                ),
            ),
        ).toString()
    }

    override fun rateLimitKeyOf(toolName: String): String? = if (toolName in NAMES) "deepseek_web" else null

    override fun isExternalSource(toolName: String): Boolean = toolName in NAMES

    override fun runsInParallel(toolName: String): Boolean = toolName in NAMES

    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        if (toolName != "web_fetch" && toolName != "web_search") return null
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrNull() ?: return null
        if (toolName == "web_search") {
            if (!context.tainted) return null
            val query = args["query"].safeStringOrNull().orEmpty().trim()
            return ToolApproval("允许小岱联网搜索？", "搜索：$query", ToolApproval.Kind.OUTBOUND)
        }
        return context.openPage(args["url"].safeStringOrNull().orEmpty().trim())
    }

    override suspend fun execute(name: String, argsJson: String): String {
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }
            .getOrDefault(JsonObject(emptyMap()))
        return when (name) {
            "web_search" -> search(
                query = args["query"].safeStringOrNull().orEmpty().trim(),
                limit = args["limit"].safeStringOrNull()?.toDoubleOrNull()?.toInt() ?: 8,
            )
            "web_fetch" -> fetch(args["url"].safeStringOrNull().orEmpty().trim())
            else -> ToolReply.notFound("tool", name)
        }
    }

    private suspend fun search(query: String, limit: Int): String {
        if (query.isBlank()) return ToolReply.missing("query")
        if (query.length > MAX_QUERY) return ToolReply.outOfRange("query", "1-$MAX_QUERY chars")
        val body = buildJsonObject {
            put("query", query)
            put("count", limit.coerceIn(1, MAX_RESULTS))
        }
        val json = when (val r = post("search", body)) {
            is Outcome.Ok -> r.json
            is Outcome.Failed -> return ToolReply.failed("web_search", r.reason)
        }
        val results = json.arr("results").orEmpty().mapNotNull { runCatching { it.jsonObject }.getOrNull() }
        if (results.isEmpty()) return ToolReply.empty("query: $query")
        return buildString {
            append("「$query」｜${results.size} 条\n")
            results.forEachIndexed { i, r ->
                append("[${i + 1}] ${r.str("title")}｜${r.str("url")}")
                r.str("site_name").takeIf { it.isNotBlank() }?.let { append("｜$it") }
                r.str("date").takeIf { it.isNotBlank() }?.let { append("｜${it.take(10)}") }
                r.str("summary").ifBlank { r.str("snippet") }.collapseWhitespace()
                    .takeIf { it.isNotBlank() }?.let { append("｜${it.take(SUMMARY_CHARS)}") }
                append("\n")
            }
        }
    }

    private suspend fun fetch(url: String): String {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return ToolReply.badFormat("url", "http(s)://…")
        }
        if (!KtorAgentWebPolicy.isPublicHttpUrl(url)) {
            return ToolReply.failed("web_fetch", KtorAgentWebPolicy.BLOCKED_MESSAGE)
        }
        localFetch?.invoke(url)?.let { return it }
        val json = when (val r = post("fetch", buildJsonObject { put("url", url) })) {
            is Outcome.Ok -> r.json
            is Outcome.Failed -> return ToolReply.failed("web_fetch", r.reason)
        }
        val content = json.str("content")
        if (content.isBlank()) return ToolReply.empty("url: $url")
        return buildString {
            json.str("title").takeIf { it.isNotBlank() }?.let { append("标题：$it\n") }
            append("URL：$url\n\n正文：\n")
            append(content.take(MAX_CONTENT_CHARS))
        }
    }

    private sealed interface Outcome {
        class Ok(val json: JsonObject) : Outcome
        class Failed(val reason: String) : Outcome
    }

    /** Retry once after a short delay on 408, 429, and 5xx; report all other failures directly. */
    private suspend fun post(endpoint: String, body: JsonObject): Outcome = withContext(Dispatchers.IO) {
        val key = apiKey.trim().takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
            ?: return@withContext Outcome.Failed("api_key_missing")
        val trimmedBase = validatedBaseUrl() ?: return@withContext Outcome.Failed("invalid_base_url")
        val url = "$trimmedBase/v1/tools/$endpoint"
        var last: Outcome = Outcome.Failed("network")
        for (attempt in 0..1) {
            requireCurrent()
            if (attempt > 0) delay(RETRY_DELAY_MS)
            requireCurrent()
            last = executePostOnce(url, key, body)
            if (!shouldRetry(last)) break
        }
        last
    }

    private fun validatedBaseUrl(): String? {
        val trimmedBase = baseUrl.trim().trimEnd('/')
        val parsed = parseUrl(trimmedBase) ?: return null
        val invalid = parsed.protocol != URLProtocol.HTTPS || parsed.host.isBlank() ||
            !parsed.user.isNullOrEmpty() || !parsed.password.isNullOrEmpty() || parsed.fragment.isNotEmpty()
        return if (invalid) null else trimmedBase
    }

    private suspend fun executePostOnce(url: String, key: String, body: JsonObject): Outcome = try {
        client.preparePost(url) {
            bearerAuth(key)
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }.execute { resp -> readPostOutcome(resp) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Outcome.Failed(e.message ?: "network")
    }

    private suspend fun readPostOutcome(resp: io.ktor.client.statement.HttpResponse): Outcome {
        requireCurrent()
        val len = resp.contentLength()
        if (len != null && len > MAX_RESPONSE_BYTES) return Outcome.Failed("response_too_large")
        val bytes = resp.bodyAsChannel().readRemaining(MAX_RESPONSE_BYTES + 1).readByteArray()
        requireCurrent()
        if (bytes.size.toLong() > MAX_RESPONSE_BYTES) return Outcome.Failed("response_too_large")
        val text = bytes.decodeToString()
        return if (resp.status.isSuccess()) {
            Outcome.Ok(AppJson.parseToJsonElement(text).jsonObject)
        } else {
            val message = runCatching {
                AppJson.parseToJsonElement(text).jsonObject.obj("error")?.get("message")?.stringValue
            }.getOrNull()
            Outcome.Failed(reasonOf(resp.status.value, message))
        }
    }

    private fun shouldRetry(outcome: Outcome): Boolean {
        val reason = (outcome as? Outcome.Failed)?.reason ?: return false
        return reason.startsWith("rate_limited") || reason.startsWith("server_") || reason.startsWith("timeout")
    }

    private fun reasonOf(code: Int, message: String?): String = when (code) {
        401 -> "api_key_invalid"
        402 -> "insufficient_balance"
        403 -> "refused_by_policy"
        404 -> "no_usable_content"
        408, 504 -> "timeout"
        429 -> "rate_limited"
        in 500..599 -> "server_$code"
        else -> message?.takeIf { it.isNotBlank() } ?: "http_$code"
    }

    private fun requireCurrent() {
        if (!current()) throw CancellationException("账号已切换")
    }

    private fun JsonObject.str(key: String): String = this[key].safeStringOrNull().orEmpty()

    private fun prop(type: String, description: String) = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    private fun params(vararg props: Pair<String, JsonObject>, required: List<String>) = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject { props.forEach { (k, v) -> put(k, v) } })
        put("required", JsonArray(required.map { JsonPrimitive(it) }))
    }

    private fun tool(name: String, description: String, params: JsonObject) = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", name)
            put("description", description)
            put("parameters", params)
        })
    }

    companion object {
        val NAMES = listOf("web_search", "web_fetch")

        const val MAX_RESULTS = 20
        private const val MAX_QUERY = 128
        private const val SUMMARY_CHARS = 300
        private const val MAX_CONTENT_CHARS = 20_000
        private const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024
        private const val RETRY_DELAY_MS = 1_000L

        private val defaultClient by lazy {
            HttpClient(toolboxEngine()) {
                expectSuccess = false
                followRedirects = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 10_000
                    socketTimeoutMillis = 30_000
                    requestTimeoutMillis = 40_000
                }
            }
        }
    }
}
