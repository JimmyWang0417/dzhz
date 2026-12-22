package com.xjtu.toolbox.agent

import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.stringValue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** [AgentTransport] 的实现。 */
class SseAgentTransport : AgentTransport {

    /** 增量回调派发器：优先 `Dispatchers.Main.immediate`；没有 Main 时取属性就抛，所以包住并退回 [Dispatchers.Default]。 */
    private val callbackDispatcher: CoroutineDispatcher =
        runCatching { Dispatchers.Main.immediate }.getOrElse { Dispatchers.Default }

    /**
     * 请求带了推理参数却被 400：非推理模型不认、组织没验证不给推理摘要，
     * 或者用户自己接的中转 / 代理压根不认这些字段（错误文案五花八门，不一定提到 reasoning）。
     */
    private class ReasoningRejected(userMessage: String, val serverMessage: String) : RuntimeException(userMessage)

    override suspend fun stream(
        config: AgentConfig,
        reqBody: JsonObject,
        onDelta: suspend (String) -> Unit,
        onReasoningDelta: suspend (String) -> Unit,
    ): AgentStreamResult {
        var emitted = false
        var body = reqBody
        var attempt = 0
        var downgrades = 0
        while (true) {
            try {
                return streamOnce(config, body,
                    onDelta = { if (it.isNotEmpty()) emitted = true; onDelta(it) },
                    onReasoningDelta = { if (it.isNotEmpty()) emitted = true; onReasoningDelta(it) },
                )
            } catch (e: ReasoningRejected) {
                // Responses：先只去掉 summary（组织未验证），还不行再整个去掉 reasoning；
                // Chat：去掉 reasoning_effort 重试一次。推理参数去光了还 400 就是别的错，原样抛。
                val next = downgradeReasoning(body, e.serverMessage)
                if (next == null || downgrades >= 2) throw RuntimeException(e.message)
                body = next
                downgrades++
            } catch (e: java.io.IOException) {
                currentCoroutineContext().ensureActive()
                // 尚未展示输出、也没有执行工具，重连不会重复写入或拼接重复回答。
                if (emitted || attempt == 2) throw e
                attempt++
                delay(1_200L * attempt)
            }
        }
    }

    private fun downgradeReasoning(body: JsonObject, serverMessage: String): JsonObject? {
        if (REASONING_EFFORT in body) return JsonObject(body - REASONING_EFFORT)
        val reasoning = body["reasoning"] as? JsonObject ?: return null
        if ("summar" in serverMessage.lowercase() && "summary" in reasoning) {
            return JsonObject(body + ("reasoning" to JsonObject(reasoning - "summary")))
        }
        return JsonObject(body - "reasoning")
    }

    /**
     * 这次 400 值不值得去掉推理参数重试：Responses 看 `reasoning`；Chat 看 `reasoning_effort`。
     * DeepSeek 官方本来就认 thinking / reasoning_effort，它的 400 是别的问题，不重试。
     */
    private fun carriesDroppableReasoning(config: AgentConfig, responses: Boolean, body: JsonObject): Boolean = when {
        responses -> body["reasoning"] != null
        config.provider == AgentConfig.PROVIDER_DEEPSEEK -> false
        else -> body[REASONING_EFFORT] != null
    }

    private suspend fun streamOnce(
        config: AgentConfig,
        reqBody: JsonObject,
        onDelta: suspend (String) -> Unit,
        onReasoningDelta: suspend (String) -> Unit,
    ): AgentStreamResult = withContext(Dispatchers.IO) {
        val responses = config.effectiveApiFormat == AgentConfig.API_RESPONSES
        val anthropic = config.effectiveApiFormat == AgentConfig.API_ANTHROPIC
        val path = config.streamPath()
        val call = httpClient.newCall(
            Request.Builder()
                .url("${config.effectiveBaseUrl}$path")
                .header("Authorization", "Bearer ${config.apiKey}")
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .apply {
                    if (anthropic) {
                        header("anthropic-version", "2023-06-01")
                        if (AgentAnthropicFormat.usesToolAddition(reqBody)) header("anthropic-beta", AgentAnthropicFormat.TOOL_ADDITION_BETA)
                    }
                }
                .post(reqBody.toString().toRequestBody(JSON))
                .build()
        )
        val cancellationWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        val resp = try {
            call.execute()
        } catch (e: java.io.IOException) {
            cancellationWatcher.cancel()
            currentCoroutineContext().ensureActive()
            throw e
        }

        try {
            resp.use {
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    val errMsg = runCatching {
                        AppJson.parseToJsonElement(errBody).jsonObject
                            .obj("error")?.get("message")?.stringValue
                    }.getOrNull() ?: "HTTP ${resp.code}"
                    if (resp.code == 400 && carriesDroppableReasoning(config, responses, reqBody)) {
                        throw ReasoningRejected(agentHttpErrorText(resp.code, errMsg), errMsg)
                    }
                    throw RuntimeException(agentHttpErrorText(resp.code, errMsg))
                }
                val source = resp.body?.source() ?: throw RuntimeException("LLM 响应为空")
                val reader = AgentStreamReader(
                    readLine = { source.readUtf8Line() },
                    onDelta = { withContext(callbackDispatcher) { onDelta(it) } },
                    onReasoningDelta = { withContext(callbackDispatcher) { onReasoningDelta(it) } },
                )
                try {
                    reader.read(config.effectiveApiFormat)
                } catch (e: AgentStreamReader.Interrupted) {
                    throw java.io.IOException(e.message, e)
                } catch (e: java.io.IOException) {
                    currentCoroutineContext().ensureActive()
                    throw e
                }
            }
        } finally {
            cancellationWatcher.cancel()
        }
    }

    companion object {
        /** 共享连接池：每次 sendMessage 重用同一 OkHttpClient，避免泄漏。 */
        private val httpClient = HttpClients.base.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)   // 流式期间连接需保持更久
            .build()

        private val JSON = "application/json; charset=utf-8".toMediaType()
        private const val REASONING_EFFORT = "reasoning_effort"
    }
}
