package com.xjtu.toolbox.agent

import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.readLineStrict
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.*
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

private fun AgentConfig.endpoint(suffix: String): String {
    if (provider == AgentConfig.PROVIDER_CUSTOM) require(baseUrl.isNotBlank()) { "请填写自定义服务地址" }
    val base = effectiveBaseUrl.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/responses")
    require(base.startsWith("https://") && base.none { it.isWhitespace() || it in "@?#\\" }) {
        "请填写 HTTPS 服务地址，不要附带密钥、参数或片段"
    }
    val parsed = Url(base)
    require(parsed.protocol == URLProtocol.HTTPS && parsed.host.isNotBlank()) { "服务地址无效" }
    require(apiKey.isNotBlank() && apiKey.none { it.isISOControl() }) { "请核对 API Key" }
    if (provider == AgentConfig.PROVIDER_CUSTOM) require(model.isNotBlank() || suffix == "models") { "请先填写模型名称" }
    return "$base/$suffix"
}

private fun HttpResponse.requireSuccess() {
    if (!status.isSuccess()) error(when (status.value) {
        401, 403 -> "服务拒绝访问，请核对 API Key 与模型权限"
        429 -> "请求过于频繁或服务额度不足"
        in 300..399 -> "服务返回重定向，请直接填写最终 HTTPS 地址"
        else -> "模型服务返回 HTTP ${status.value}，请检查地址和模型名称"
    })
}

/** Only local functions advertised on this exact request, never server-side or previous tools. */
private fun JsonObject.declaredFunctions(format: String): Set<String> {
    val tools = this["tools"] as? JsonArray ?: return emptySet()
    if (this["tool_choice"] == JsonPrimitive("none")) return emptySet()
    return tools.mapNotNullTo(mutableSetOf()) { element ->
        val tool = element as? JsonObject ?: return@mapNotNullTo null
        val function = when (format) {
            AgentConfig.API_CHAT -> if (tool["type"] == JsonPrimitive("function")) tool["function"] as? JsonObject else null
            AgentConfig.API_RESPONSES -> tool.takeIf { it["type"] == JsonPrimitive("function") }
            AgentConfig.API_ANTHROPIC -> tool.takeIf { "type" !in it && it["input_schema"] is JsonObject }
            else -> null
        }
        (function?.get("name") as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
    }
}

private fun AgentStreamResult.hasDeclaredCalls(declared: Set<String>): Boolean {
    val ids = mutableSetOf<String>()
    return toolCalls.isNotEmpty() && toolCalls.all { call ->
        call.name in declared && call.id.isNotBlank() && call.id.none { it.isISOControl() } && ids.add(call.id) &&
            try {
                Json.parseToJsonElement(call.arguments) is JsonObject
            } catch (_: IllegalArgumentException) {
                false
            }
    }
}

/** Use the account-bound, no-redirect client. Never retry or dispatch tool requests here. */
internal class KtorAgentWire(
    private val chatClient: HttpClient,
    private val current: () -> Boolean,
    private val callbacks: CoroutineDispatcher = Dispatchers.Main,
) : AgentTransport {
    override val allowAutomaticContinuation = false

    private fun requireCurrent() {
        if (!current()) throw CancellationException("账号已切换")
    }

    suspend fun models(config: AgentConfig): List<String> {
        requireCurrent()
        val endpoint = config.endpoint("models")
        return chatClient.prepareGet(endpoint) {
            bearerAuth(config.apiKey.trim())
        }.execute { response ->
            response.requireSuccess()
            val limit = 8L * 1024 * 1024
            val bytes = response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
            check(bytes.size <= limit) { "模型列表过长" }
            requireCurrent()
            parseAgentModels(bytes.decodeToString())
        }
    }

    override suspend fun stream(
        config: AgentConfig,
        reqBody: JsonObject,
        onDelta: suspend (String) -> Unit,
        onReasoningDelta: suspend (String) -> Unit,
    ): AgentStreamResult {
        requireCurrent()
        val declared = reqBody.declaredFunctions(config.effectiveApiFormat)
        val endpoint = config.endpoint(config.streamPath().removePrefix("/"))
        return chatClient.preparePost(endpoint) {
            bearerAuth(config.apiKey.trim())
            contentType(ContentType.Application.Json)
            accept(ContentType.Text.EventStream)
            if (config.effectiveApiFormat == AgentConfig.API_ANTHROPIC) {
                header("anthropic-version", "2023-06-01")
            }
            setBody(reqBody.toString())
        }.execute { response ->
            requireCurrent()
            if (response.status.value == 400 && config.effectiveApiFormat == AgentConfig.API_RESPONSES) {
                error("模型服务拒绝请求，请检查接口格式或尝试关闭思考后重新发送")
            }
            response.requireSuccess()
            val channel = response.bodyAsChannel()
            var remaining = 16 * 1024 * 1024
            var visible = 0
            val reader = AgentStreamReader(
                readLine = {
                    requireCurrent()
                    channel.readLineStrict(1_048_576L)?.also {
                        remaining -= it.length + 1
                        check(remaining >= 0) { "单次回复过长" }
                    }
                },
                onDelta = { fragment ->
                    visible += fragment.length
                    check(visible <= 4_000_000) { "单次回复过长" }
                    withContext(callbacks) { requireCurrent(); onDelta(fragment) }
                },
                onReasoningDelta = { fragment ->
                    withContext(callbacks) { requireCurrent(); onReasoningDelta(fragment) }
                },
            )
            val result = try {
                reader.read(config.effectiveApiFormat)
            } catch (_: AgentStreamReader.ProviderFailure) {
                error("模型服务中断，请核对模型和接口设置")
            }
            requireCurrent()
            // Chat-compatible services can finish an actual function call with "stop".
            // Never expose partial calls from a cutoff, refusal or aborted stream.
            if (result.finishReason == "tool_calls" ||
                (result.finishReason == "stop" && result.toolCalls.isNotEmpty())) {
                check((result.finishReason == "tool_calls" || config.effectiveApiFormat == AgentConfig.API_CHAT) &&
                    result.hasDeclaredCalls(declared)) { "该请求需要未启用的工具或工具调用格式无效" }
                requireCurrent()
                return@execute result
            }
            if (result.content.isEmpty() && result.finishReason == "stop") error("没有收到正文，请检查模型和接口格式")
            // Keep opaque native blocks only when the runner needs them for this tool round.
            AgentStreamResult(result.content, result.reasoningContent, emptyList(), result.finishReason, result.totalTokens)
        }
    }
}
