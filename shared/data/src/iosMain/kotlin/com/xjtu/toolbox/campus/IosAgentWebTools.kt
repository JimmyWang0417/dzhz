// l10n-ignore-file
package com.xjtu.toolbox.campus

import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentTools
import com.xjtu.toolbox.agent.OwnIdentity
import com.xjtu.toolbox.agent.ToolApproval
import com.xjtu.toolbox.agent.ToolCallContext
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.pageApproval
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.collapseWhitespace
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** `web_search` / `web_fetch`：DeepSeek 官方的搜索与网页读取，工具说明和返回格式与其他端的 `DeepSeekWebTools` 相同。 */
class IosAgentWebTools(
    private val apiKey: String,
    /** 本人是谁，网址里带了这些就先问（见 [pageApproval]）。 */
    private val own: () -> OwnIdentity,
) : AgentTools {

    override val toolDefinitions: String = """[
{"type":"function","function":{"name":"web_search","description":"联网搜索，返回标题、URL、来源、日期、摘要。","parameters":{"type":"object","properties":{"query":{"type":"string","description":"关键词，最长 128 字。支持 site:（多个用 OR）、-site:、\"精确短语\"、-排除词、after:/before:（年或日期）。学校官网是 xjtu.edu.cn。"},"limit":{"type":"integer","description":"条数，默认 8，上限 $MAX_RESULTS。"}},"required":["query"]}}},
{"type":"function","function":{"name":"web_fetch","description":"读取网页正文，转 Markdown，约一万字。","parameters":{"type":"object","properties":{"url":{"type":"string","description":"http(s) URL。"}},"required":["url"]}}}
]"""

    override fun rateLimitKeyOf(toolName: String): String? = "deepseek_web"
    override fun isExternalSource(toolName: String): Boolean = toolName in NAMES
    override fun runsInParallel(toolName: String): Boolean = toolName in NAMES

    /** 联网搜索不问；打开网页只在网址里带着本人信息时问，规则在公共层。 */
    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? =
        if (toolName == "web_fetch") pageApproval(parse(argsJson).text("url"), own()) else null

    override suspend fun execute(name: String, argsJson: String): String {
        val args = parse(argsJson)
        return when (name) {
            "web_search" -> search(args.text("query"), args.text("limit").toDoubleOrNull()?.toInt() ?: 8)
            "web_fetch" -> fetch(args.text("url"))
            else -> ToolReply.notFound("tool", name)
        }
    }

    private suspend fun search(query: String, limit: Int): String {
        if (query.isEmpty()) return ToolReply.missing("query")
        if (query.length > MAX_QUERY) return ToolReply.outOfRange("query", "1-$MAX_QUERY chars")
        val reply = post("search", buildJsonObject {
            put("query", query)
            put("count", limit.coerceIn(1, MAX_RESULTS))
        })
        val json = reply.json ?: return ToolReply.failed("web_search", reply.failure)
        val results = json.arr("results").orEmpty().filterIsInstance<JsonObject>()
        if (results.isEmpty()) return ToolReply.empty("query: $query")
        return buildString {
            append("「$query」｜${results.size} 条\n")
            results.forEachIndexed { index, item ->
                append("[${index + 1}] ${item.text("title")}｜${item.text("url")}")
                item.text("site_name").takeIf { it.isNotEmpty() }?.let { append("｜$it") }
                item.text("date").takeIf { it.isNotEmpty() }?.let { append("｜${it.take(10)}") }
                item.text("summary").ifEmpty { item.text("snippet") }.collapseWhitespace()
                    .takeIf { it.isNotEmpty() }?.let { append("｜${it.take(SUMMARY_CHARS)}") }
                append("\n")
            }
        }
    }

    private suspend fun fetch(url: String): String {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return ToolReply.badFormat("url", "http(s)://…")
        }
        val reply = post("fetch", buildJsonObject { put("url", url) })
        val json = reply.json ?: return ToolReply.failed("web_fetch", reply.failure)
        val content = json.text("content")
        if (content.isEmpty()) return ToolReply.empty("url: $url")
        val title = json.text("title").takeIf { it.isNotEmpty() }?.let { "标题：$it\n" }.orEmpty()
        return "${title}URL：$url\n\n正文：\n${content.take(MAX_CONTENT_CHARS)}"
    }

    private class Reply(val json: JsonObject?, val failure: String = "")

    /** 超时、限流、服务端出错按接口文档等一秒再试一次；其余错误把原因交给模型。 */
    private suspend fun post(endpoint: String, body: JsonObject): Reply = withContext(Dispatchers.IO) {
        val first = request(endpoint, body)
        val retry = listOf("rate_limited", "server_", "timeout").any(first.failure::startsWith)
        if (!retry) return@withContext first
        delay(1_000)
        request(endpoint, body)
    }

    private suspend fun request(endpoint: String, body: JsonObject): Reply = try {
        agentHttpClient.preparePost("${AgentConfig.DEEPSEEK_BASE_URL}/v1/tools/$endpoint") {
            bearerAuth(apiKey)
            contentType(ContentType.Application.Json)
            timeout { requestTimeoutMillis = 40_000 }
            setBody(body.toString())
        }.execute { response ->
            val bytes = response.bodyAsChannel().readRemaining(MAX_RESPONSE_BYTES + 1).readByteArray()
            if (bytes.size > MAX_RESPONSE_BYTES) throw IOException("response_too_large")
            val json = runCatching { AppJson.parseToJsonElement(bytes.decodeToString()).jsonObject }.getOrNull()
            if (response.status.isSuccess()) Reply(json, "bad_response")
            else Reply(null, reasonOf(response.status.value, json?.obj("error")?.text("message")))
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (e: Exception) {
        Reply(null, e.message ?: "network")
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

    private fun parse(argsJson: String): JsonObject =
        runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    private fun JsonObject.text(key: String): String = this[key].safeStringOrNull().orEmpty().trim()

    private companion object {
        val NAMES = setOf("web_search", "web_fetch")
        const val MAX_RESULTS = 20
        const val MAX_QUERY = 128
        const val SUMMARY_CHARS = 300
        const val MAX_CONTENT_CHARS = 20_000
        const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024
    }
}
