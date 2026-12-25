package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.stringValue
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.parseUrl
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * [AgentTitleGen] 的纯 Ktor 实现，供 HarmonyOS / iOS 等 `ktorMain` 目标复用。
 *
 * 与 OkHttp 版本保持同一套规则：
 * 1. 显式关掉思考（`thinking: {"type": "disabled"}` + `reasoning_effort: "none"`），400 时降级重试一次。
 * 2. 只读 `content`（Chat）或 `message.output_text`（Responses），绝不读 `reasoning_content`。
 * 3. 过滤转述式标题（[looksLikeMeta]），再用 [sanitizeAgentTitle] 截断。
 * 4. 仅向 HTTPS 地址发请求，不跟随重定向，限制响应体大小，并在请求前后核对会话归属。
 */
internal object KtorAgentTitleGen {

    private const val MAX_RESPONSE_BYTES = 1L * 1024 * 1024

    private val defaultClient by lazy {
        HttpClient(toolboxEngine()) {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 20_000
                requestTimeoutMillis = 25_000
            }
        }
    }

    suspend fun generate(
        config: AgentConfig,
        userMsg: String,
        assistantMsg: String,
        client: HttpClient = defaultClient,
        current: () -> Boolean = { true },
    ): String? = withContext(Dispatchers.IO) {
        if (!current()) return@withContext null
        val apiKey = config.apiKey.trim()
        if (apiKey.isBlank() || apiKey.any { it.isISOControl() }) return@withContext null
        val floor = OpenAiReasoningCaps.floorOf(config)
        if (floor != null) {
            val official = config.provider == AgentConfig.PROVIDER_OPENAI
            val responses = config.effectiveApiFormat == AgentConfig.API_RESPONSES
            val known = if (responses) {
                requestResponses(config, apiKey, userMsg, assistantMsg, effort = floor.wire, retryOn400 = !official, client = client, current = current)
            } else {
                requestKnownChat(config, apiKey, userMsg, assistantMsg, floor, retryOn400 = !official, client = client, current = current)
            }
            return@withContext when (known) {
                is Attempt.Done -> known.title
                Attempt.Rejected -> (
                    if (responses) requestResponses(config, apiKey, userMsg, assistantMsg, effort = null, retryOn400 = false, client = client, current = current)
                    else request(config, apiKey, userMsg, assistantMsg, disableThinking = false, client = client, current = current)
                ).let { (it as? Attempt.Done)?.title }
            }
        }
        if (config.effectiveApiFormat == AgentConfig.API_RESPONSES) {
            return@withContext when (
                val first = requestResponses(config, apiKey, userMsg, assistantMsg, effort = "low", retryOn400 = true, client = client, current = current)
            ) {
                is Attempt.Done -> first.title
                Attempt.Rejected -> (
                    requestResponses(config, apiKey, userMsg, assistantMsg, effort = null, retryOn400 = false, client = client, current = current) as? Attempt.Done
                )?.title
            }
        }
        when (val first = request(config, apiKey, userMsg, assistantMsg, disableThinking = true, client = client, current = current)) {
            is Attempt.Done -> first.title
            Attempt.Rejected -> (request(config, apiKey, userMsg, assistantMsg, disableThinking = false, client = client, current = current) as? Attempt.Done)?.title
        }
    }

    private sealed interface Attempt {
        class Done(val title: String?) : Attempt
        data object Rejected : Attempt
    }

    private fun endpoint(config: AgentConfig, suffix: String): String? {
        if (config.provider == AgentConfig.PROVIDER_CUSTOM && config.baseUrl.isBlank()) return null
        val base = config.effectiveBaseUrl.trim().trimEnd('/')
            .removeSuffix("/chat/completions")
            .removeSuffix("/responses")
        if (!base.startsWith("https://") || base.any { it.isWhitespace() || it in "@?#\\" }) return null
        val parsed = parseUrl(base) ?: return null
        if (parsed.protocol != URLProtocol.HTTPS || parsed.host.isBlank()) return null
        return "$base/$suffix"
    }

    private suspend fun request(
        config: AgentConfig,
        apiKey: String,
        userMsg: String,
        assistantMsg: String,
        disableThinking: Boolean,
        client: HttpClient,
        current: () -> Boolean,
    ): Attempt {
        val openAi = config.provider == AgentConfig.PROVIDER_OPENAI
        val reqBody = buildJsonObject {
            put("model", config.effectiveModel)
            put("messages", chatMessages(userMsg, assistantMsg))
            if (disableThinking) {
                if (openAi) {
                    put("max_completion_tokens", 64)
                } else {
                    put("temperature", 0.3)
                    put("max_tokens", 64)
                    put("thinking", buildJsonObject {
                        put("type", "disabled")
                    })
                }
                put("reasoning_effort", "none")
            }
        }
        return postJson(config, apiKey, "chat/completions", reqBody, rejectOn400 = disableThinking, client = client, current = current, parse = ::parseTitle)
    }

    private suspend fun requestKnownChat(
        config: AgentConfig,
        apiKey: String,
        userMsg: String,
        assistantMsg: String,
        floor: OpenAiReasoningCaps.Floor,
        retryOn400: Boolean,
        client: HttpClient,
        current: () -> Boolean,
    ): Attempt {
        val reqBody = buildJsonObject {
            put("model", config.effectiveModel)
            put("messages", chatMessages(userMsg, assistantMsg))
            floor.wire?.let { put("reasoning_effort", it) }
            if (floor == OpenAiReasoningCaps.Floor.NONE || floor == OpenAiReasoningCaps.Floor.NOT_REASONING) {
                put("max_completion_tokens", 64)
            }
        }
        return postJson(config, apiKey, "chat/completions", reqBody, rejectOn400 = retryOn400, client = client, current = current, parse = ::parseTitle)
    }

    private suspend fun requestResponses(
        config: AgentConfig,
        apiKey: String,
        userMsg: String,
        assistantMsg: String,
        effort: String?,
        retryOn400: Boolean,
        client: HttpClient,
        current: () -> Boolean,
    ): Attempt {
        val reqBody = buildJsonObject {
            put("model", config.effectiveModel)
            put("instructions", SYSTEM_PROMPT)
            put("input", userContent(userMsg, assistantMsg))
            put("store", false)
            effort?.let { put("reasoning", buildJsonObject { put("effort", it) }) }
        }
        return postJson(config, apiKey, "responses", reqBody, rejectOn400 = retryOn400, client = client, current = current, parse = ::parseResponsesTitle)
    }

    private suspend fun postJson(
        config: AgentConfig,
        apiKey: String,
        suffix: String,
        reqBody: JsonObject,
        rejectOn400: Boolean,
        client: HttpClient,
        current: () -> Boolean,
        parse: (String?) -> String?,
    ): Attempt {
        val url = endpoint(config, suffix) ?: return Attempt.Done(null)
        return try {
            if (!current()) return Attempt.Done(null)
            checkSessionGuard()
            client.preparePost(url) {
                bearerAuth(apiKey)
                contentType(ContentType.Application.Json)
                setBody(reqBody.toString())
            }.execute { resp ->
                if (!current()) return@execute Attempt.Done(null)
                if (resp.status.value == 400 && rejectOn400) return@execute Attempt.Rejected
                if (!resp.status.isSuccess()) return@execute Attempt.Done(null)
                val len = resp.contentLength()
                if (len != null && len > MAX_RESPONSE_BYTES) return@execute Attempt.Done(null)
                val bytes = resp.bodyAsChannel().readRemaining(MAX_RESPONSE_BYTES + 1).readByteArray()
                if (!current() || bytes.isEmpty() || bytes.size > MAX_RESPONSE_BYTES) return@execute Attempt.Done(null)
                Attempt.Done(parse(bytes.decodeToString()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Attempt.Done(null)
        }
    }

    private fun chatMessages(userMsg: String, assistantMsg: String) = buildJsonArray {
        add(buildJsonObject {
            put("role", "system")
            put("content", SYSTEM_PROMPT)
        })
        add(buildJsonObject {
            put("role", "user")
            put("content", userContent(userMsg, assistantMsg))
        })
    }

    private const val SYSTEM_PROMPT =
        "为对话起标题：一个不超过 8 个字的名词短语，写主题，不转述提问。\n" +
            "不以「用户」「助手」「关于」「如何」开头，不含「询问」「想让我」这类动作词；只输出标题，不加标点。\n" +
            "例：问这周有没有考试 → 本周考试；帮我把实验加进日程 → 实验日程"

    private fun userContent(userMsg: String, assistantMsg: String): String =
        "【用户】${userMsg.take(300)}" + assistantMsg.takeIf { it.isNotBlank() }?.let { "\n【助手】${it.take(300)}" }.orEmpty()

    private fun parseResponsesTitle(body: String?): String? {
        body ?: return null
        val output = AppJson.parseToJsonElement(body).jsonObject.arr("output") ?: return null
        val raw = output.mapNotNull { it as? JsonObject }
            .filter { it["type"]?.stringValue == "message" }
            .flatMap { it.arr("content").orEmpty() }
            .mapNotNull { it as? JsonObject }
            .filter { it["type"]?.stringValue == "output_text" }
            .joinToString("") { it["text"]?.stringValue.orEmpty() }
        return cleanTitle(raw)
    }

    private fun parseTitle(body: String?): String? {
        body ?: return null
        val msg = AppJson.parseToJsonElement(body).jsonObject
            .arr("choices")?.firstOrNull()?.jsonObject
            ?.obj("message") ?: return null
        return cleanTitle(msg["content"]?.takeIf { !it.isNull }?.stringValue)
    }

    private fun cleanTitle(content: String?): String? {
        val raw = content?.takeIf { it.isNotBlank() } ?: return null
        val lastLine = raw.trim().lines().lastOrNull { it.isNotBlank() }?.trim()
            ?: return null
        return lastLine
            .trim('"', '\u201c', '\u201d', '\u300c', '\u300d', '\u300a', '\u300b', '。', '.', ' ')
            .takeIf { it.isNotBlank() && !looksLikeMeta(it) }
            ?.let { sanitizeAgentTitle(it, "", AGENT_TITLE_MAX_CHARS) }
            ?.takeIf { it.isNotBlank() }
    }

    private fun looksLikeMeta(title: String): Boolean {
        val metaPrefixes = listOf("用户", "助手", "这段对话", "该对话", "本次对话", "根据", "以下是", "标题")
        if (metaPrefixes.any { title.startsWith(it) }) return true
        val metaWords = listOf("想让我", "询问", "生成标题", "这轮对话", "概括", "总结如下")
        return metaWords.any { title.contains(it) }
    }
}

private val IPV4_HOST = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
private val NUMERIC_HOST = Regex("""^(?:\d+|0x[0-9a-f]+)$""")

/** 校验内联 Markdown 图片地址：仅允许公网 HTTPS，拒绝凭据、片段、回环及内网字面量。 */
internal fun safeHttpsImageUrl(raw: String): Url? {
    if (raw.isBlank() || raw.length > 4096) return null
    if (raw.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return null
    if (!raw.startsWith("https://", ignoreCase = true)) return null
    val parsed = parseUrl(raw) ?: return null
    if (parsed.protocol != URLProtocol.HTTPS) return null
    if (!parsed.user.isNullOrEmpty() || !parsed.password.isNullOrEmpty()) return null
    if (parsed.fragment.isNotEmpty()) return null
    val host = parsed.host.trim().trimEnd('.').lowercase()
    if (host.isEmpty() || !host.contains('.') || '[' in host || ']' in host) return null
    if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) return null
    if (NUMERIC_HOST.matches(host)) return null
    IPV4_HOST.matchEntire(host)?.let { match ->
        val octets = match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
        if (octets.any { it !in 0..255 }) return null
        val (a, b) = octets[0] to octets[1]
        if (a == 0 || a == 10 || a == 127 || a >= 224) return null
        if (a == 169 && b == 254) return null
        if (a == 172 && b in 16..31) return null
        if (a == 192 && b == 168) return null
        if (a == 100 && b in 64..127) return null
    }
    return parsed
}

/** 通过无重定向 Ktor 客户端安全拉取 HTTPS 远程图片字节；超限或异常返回 null。 */
internal suspend fun fetchSafeHttpsImageBytes(
    url: String,
    client: HttpClient,
    maxBytes: Long = 8L * 1024 * 1024,
    current: () -> Boolean = { true },
): ByteArray? {
    if (!current() || maxBytes <= 0) return null
    val target = safeHttpsImageUrl(url) ?: return null
    return try {
        client.prepareGet(target).execute { resp ->
            if (!current() || !resp.status.isSuccess()) return@execute null
            val contentLength = resp.contentLength()
            if (contentLength != null && contentLength > maxBytes) return@execute null
            val mime = resp.headers[HttpHeaders.ContentType]
                ?.substringBefore(';')?.trim()?.lowercase()
            if (mime != null && mime.isNotEmpty() && !mime.startsWith("image/") && mime != "application/octet-stream") {
                return@execute null
            }
            val bytes = resp.bodyAsChannel().readRemaining(maxBytes + 1).readByteArray()
            if (!current() || bytes.isEmpty() || bytes.size.toLong() > maxBytes) null else bytes
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
