// l10n-ignore-file
package com.xjtu.toolbox.campus

import com.xjtu.toolbox.agent.AGENT_TITLE_MAX_CHARS
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.OpenAiReasoningCaps
import com.xjtu.toolbox.agent.sanitizeAgentTitle
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeStringOrNull
import io.ktor.client.plugins.timeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * 首条消息发出后把对话概括成短标题，规则与其他端的 `AgentTitleGen` 一致。拿不到就返回 null，由界面截首条消息。
 * 起标题不需要思考，所以先带上关思考的参数；后端不认（HTTP 400）才去掉再试一次。
 */
suspend fun iosAgentTitle(config: AgentConfig, userMsg: String, assistantMsg: String): String? =
    withContext(Dispatchers.IO) {
        val key = config.apiKey.trim()
        if (key.isEmpty() || key.any { it.isISOControl() }) return@withContext null
        val base = config.effectiveBaseUrl.trim().trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/responses")
        if (!base.startsWith("https://")) return@withContext null
        val responses = config.effectiveApiFormat == AgentConfig.API_RESPONSES
        val url = base + if (responses) "/responses" else "/chat/completions"
        val question = "【用户】${userMsg.take(300)}" +
            assistantMsg.takeIf { it.isNotBlank() }?.let { "\n【助手】${it.take(300)}" }.orEmpty()
        val plain = if (responses) responsesBody(config, question) else chatBody(config, question)
        try {
            val first = post(url, key, JsonObject(plain + quietOptions(config, responses)))
            val body = if (first.status == 400) post(url, key, plain) else first
            body.text?.let { cleanTitle(if (responses) responsesText(it) else chatText(it)) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

private const val PROMPT =
    "为对话起标题：一个不超过 8 个字的名词短语，写主题，不转述提问。\n" +
        "不以「用户」「助手」「关于」「如何」开头，不含「询问」「想让我」这类动作词；只输出标题，不加标点。\n" +
        "例：问这周有没有考试 → 本周考试；帮我把实验加进日程 → 实验日程"

private fun chatBody(config: AgentConfig, question: String) = buildJsonObject {
    put("model", config.effectiveModel)
    putJsonArray("messages") {
        add(buildJsonObject { put("role", "system"); put("content", PROMPT) })
        add(buildJsonObject { put("role", "user"); put("content", question) })
    }
}

private fun responsesBody(config: AgentConfig, question: String) = buildJsonObject {
    put("model", config.effectiveModel)
    put("instructions", PROMPT)
    put("input", question)
    put("store", false)
}

/** 关思考、限长度的参数。各家认的字段不同，已知的 OpenAI 型号按能力表给最低档。 */
private fun quietOptions(config: AgentConfig, responses: Boolean) = buildJsonObject {
    val floor = OpenAiReasoningCaps.floorOf(config)
    when {
        responses -> (if (floor == null) "low" else floor.wire)?.let { effort ->
            put("reasoning", buildJsonObject { put("effort", effort) })
        }
        floor != null -> {
            floor.wire?.let { put("reasoning_effort", it) }
            // 还要思考的型号不能限长度：思考也算在里面，会把额度吃光
            if (floor == OpenAiReasoningCaps.Floor.NONE || floor == OpenAiReasoningCaps.Floor.NOT_REASONING) {
                put("max_completion_tokens", 64)
            }
        }
        config.provider == AgentConfig.PROVIDER_OPENAI -> {
            put("max_completion_tokens", 64)
            put("reasoning_effort", "none")
        }
        else -> {
            put("temperature", 0.3)
            put("max_tokens", 64)
            put("thinking", buildJsonObject { put("type", "disabled") })
            put("reasoning_effort", "none")
        }
    }
}

/** [text] 为 null 表示服务端没给成功的回应。 */
private class TitleReply(val status: Int, val text: String?)

private suspend fun post(url: String, key: String, body: JsonObject): TitleReply =
    agentHttpClient.preparePost(url) {
        bearerAuth(key)
        contentType(ContentType.Application.Json)
        timeout { requestTimeoutMillis = 25_000 }
        setBody(body.toString())
    }.execute { response ->
        val text = if (!response.status.isSuccess()) null else {
            response.bodyAsChannel().readRemaining(1L * 1024 * 1024).readByteArray().decodeToString()
        }
        TitleReply(response.status.value, text)
    }

/** 只认正文；思考过程不是答案。 */
private fun chatText(body: String): String? =
    (AppJson.parseToJsonElement(body).jsonObject.arr("choices")?.firstOrNull() as? JsonObject)
        ?.obj("message")?.get("content").safeStringOrNull()

private fun responsesText(body: String): String =
    AppJson.parseToJsonElement(body).jsonObject.arr("output").orEmpty()
        .filterIsInstance<JsonObject>()
        .filter { it["type"].safeStringOrNull() == "message" }
        .flatMap { it.arr("content").orEmpty() }
        .filterIsInstance<JsonObject>()
        .filter { it["type"].safeStringOrNull() == "output_text" }
        .joinToString("") { it["text"].safeStringOrNull().orEmpty() }

private val META_PREFIXES = listOf("用户", "助手", "这段对话", "该对话", "本次对话", "根据", "以下是", "标题")
private val META_WORDS = listOf("想让我", "询问", "生成标题", "这轮对话", "概括", "总结如下")

private fun cleanTitle(content: String?): String? {
    val line = content?.lines()?.lastOrNull { it.isNotBlank() }?.trim() ?: return null
    val title = line.trim('"', '“', '”', '「', '」', '《', '》', '。', '.', ' ')
    // 转述提问的不是标题，宁可退回首条消息
    if (title.isBlank() || META_PREFIXES.any(title::startsWith) || META_WORDS.any { it in title }) return null
    return sanitizeAgentTitle(title, "", AGENT_TITLE_MAX_CHARS).takeIf { it.isNotBlank() }
}
