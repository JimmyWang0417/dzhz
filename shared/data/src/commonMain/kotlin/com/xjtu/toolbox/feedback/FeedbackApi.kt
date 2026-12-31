// l10n-ignore-file
package com.xjtu.toolbox.feedback

import kotlinx.coroutines.*
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.encodeUrlComponent
import kotlin.concurrent.Volatile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** 反馈后端（Cloudflare Workers + D1）的客户端。 */
object FeedbackApi {

    const val DEFAULT_BASE_URL = "https://api.dzhz.top/feedback"

    /** 后端地址 + 三个只用于展示的端字段。 */
    data class Config(
        val baseUrl: String = DEFAULT_BASE_URL,
        /** 「版本」列的值。 */
        val versionLabel: String,
        /** 「机型」列：Android = `"${Build.MANUFACTURER} ${Build.MODEL}"`；桌面 = 宿主机说明。 */
        val deviceLabel: String,
        /** 「系统」列：Android = `"Android ${RELEASE} / API ${SDK_INT}"`；桌面 = 宿主 OS。 */
        val osLabel: String,
        /** 提交时才取的运行诊断（Android：近几次启动耗时），拼在「系统」列后面；空串不拼。 */
        val diagnostics: () -> String = { "" },
    )

    /** 单个投票的实时汇总结果。 */
    data class PollLiveSummary(
        val voters: Int,
        val counts: Map<String, Int>,
        val updatedAt: Long,
        /** 这台设备投的选项，没投过是空的；没问、或服务端没说时为 null。 */
        val mine: List<String>? = null,
    )

    /** 宿主注入的配置；没注入（或 baseUrl 为空串）时整条链降级回外链，见 [isConfigured]。 */
    @Volatile
    var config: Config? = null

    /** 地址配全时可用；置空可整体降级成 GitHub Issue 外链。 */
    val isConfigured: Boolean
        get() = config?.baseUrl?.isNotBlank() ?: false

    /**
     * 提交一条反馈。
     *
     * [fingerprint] 只有崩溃上报才带：App 从异常对象算出的指纹，后台按它把同一种崩溃归组。
     */
    suspend fun submit(
        ticket: String,
        category: String,
        content: String,
        contact: String,
        anonId: String,
        version: String? = null,
        fingerprint: String? = null,
    ) = send(ticket, category, content, contact, anonId, version, null, fingerprint, includeStartup = category == "崩溃")

    internal suspend fun send(
        ticket: String, category: String, content: String, contact: String, anonId: String,
        version: String?, device: FeedbackDeviceInfo?, fingerprint: String? = null,
        includeStartup: Boolean = false,
    ): Unit = withContext(Dispatchers.IO) {
        val cfg = requireConfig()
        val diag = if (!includeStartup || device != null || cfg.osLabel.isBlank()) "" else runCatching { cfg.diagnostics() }.getOrDefault("")
        val system = if (diag.isBlank()) cfg.osLabel else "${cfg.osLabel} · $diag"
        val body = buildJsonObject {
            put("ticket", ticket)
            put("category", category)
            put("content", content)
            put("contact", contact)
            put("anonId", anonId)
            put("version", version ?: cfg.versionLabel)
            (device?.model ?: cfg.deviceLabel).takeIf { it.isNotBlank() }?.let { put("device", it) }
            (device?.system ?: system).takeIf { it.isNotBlank() }?.let { put("system", it) }
            if (!fingerprint.isNullOrBlank()) put("fingerprint", fingerprint)
        }.toString()
        executeJson("${baseUrl(cfg)}/submit", "提交反馈", body)
    }

    /** 拉取这些工单号对应的回复（同一工单的多次回复见 [FeedbackReply.history]）。全部失败抛异常，让调用方保留缓存。 */
    suspend fun replies(tickets: List<String>): Map<String, FeedbackReply> =
        withContext(Dispatchers.IO) {
            val cfg = requireConfig()
            val wanted = tickets.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
            if (wanted.isEmpty()) return@withContext emptyMap()
            val found = linkedMapOf<String, FeedbackReply>()
            wanted.chunked(20).forEach { batch ->
                val encoded = encodeUrlComponent(batch.joinToString(","))
                val json = executeJson("${baseUrl(cfg)}/replies?tickets=$encoded", "回复拉取失败")
                val arr = json["replies"] as? JsonArray ?: return@forEach
                for (i in 0 until arr.size) {
                    val row = arr[i] as? JsonObject ?: continue
                    val ticket = row.text("ticket").trim().uppercase()
                    val text = row.text("text")
                    if (ticket.isEmpty() || text.isBlank()) continue
                    found[ticket] = FeedbackReply(
                        text = text,
                        time = row.text("time"),
                        by = row.text("by"),
                        history = feedbackHistoryOf(row["history"]),
                    )
                }
            }
            found
        }

    /** 「大家在问」公开问答（D1 聚合 + 边缘缓存）。 */
    suspend fun publicQa(): List<FeedbackPublicQa> = withContext(Dispatchers.IO) {
        val cfg = requireConfig()
        val json = executeJson("${baseUrl(cfg)}/public-qa", "公开问答拉取失败")
        val items = json["items"] as? JsonArray ?: return@withContext emptyList()
        buildList {
            for (i in 0 until items.size) {
                val o = items[i] as? JsonObject ?: continue
                val question = o.text("question")
                val answer = o.text("answer")
                if (question.isBlank() || answer.isBlank()) continue
                add(
                    FeedbackPublicQa(
                        question = question,
                        answer = answer,
                        category = o.text("category"),
                        by = o.text("by"),
                    ),
                )
            }
        }
    }

    /** 提交或覆盖一条投票。 */
    suspend fun vote(
        pollId: String,
        selected: List<String>,
        anonId: String,
    ): Unit = withContext(Dispatchers.IO) {
        val cfg = requireConfig()
        val body = buildJsonObject {
            put("pollId", pollId)
            put("anonId", anonId)
            put("selected", buildJsonArray { selected.forEach { add(JsonPrimitive(it)) } })
        }.toString()
        executeJson("${baseUrl(cfg)}/polls/vote", "提交投票失败", body)
    }

    /** 拉取多个投票的实时计数与参与人数。给了 [anonId] 时顺带问这台设备投的是哪个。 */
    suspend fun pollResults(pollIds: List<String>, anonId: String? = null): Map<String, PollLiveSummary> =
        withContext(Dispatchers.IO) {
            val cfg = requireConfig()
            val wanted = pollIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (wanted.isEmpty()) return@withContext emptyMap()
            val out = linkedMapOf<String, PollLiveSummary>()
            val who = anonId?.let { "&anonId=" + encodeUrlComponent(it) }.orEmpty()
            wanted.chunked(20).forEach { batch ->
                val encoded = encodeUrlComponent(batch.joinToString(","))
                val json = executeJson("${baseUrl(cfg)}/polls/results?ids=$encoded$who", "投票结果拉取失败")
                val polls = json["polls"] as? JsonObject ?: return@forEach
                for (id in polls.keys) {
                    val obj = polls[id] as? JsonObject ?: continue
                    val voters = obj.intOr("voters", 0)
                    val updatedAt = obj.longOr("updatedAt", 0L)
                    val countsObj = obj["counts"] as? JsonObject ?: JsonObject(emptyMap())
                    val counts = buildMap {
                        for (opt in countsObj.keys) {
                            put(opt, countsObj.intOr(opt, 0))
                        }
                    }
                    val mine = if ("mine" in obj) (obj["mine"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content } else null
                    out[id] = PollLiveSummary(voters = voters, counts = counts, updatedAt = updatedAt, mine = mine)
                }
            }
            out
        }

    private suspend fun executeJson(url: String, action: String, body: String? = null): JsonObject {
        val (status, raw) = feedbackRequest(url, body)
        val json = parse(raw)
        if (status !in 200..299) {
            val msg = json.text("error").ifBlank { "HTTP $status" }
            error("$action：$msg")
        }
        return json
    }

    private fun baseUrl(cfg: Config): String = cfg.baseUrl.trim().trimEnd('/')

    private fun requireConfig(): Config =
        config?.takeIf { it.baseUrl.isNotBlank() }
            ?: error("反馈后端未配置（FeedbackApi.config 还是 null 或 baseUrl 为空，见 isConfigured）")

    private fun parse(raw: String): JsonObject =
        runCatching { AppJson.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

    private fun JsonObject.text(key: String): String {
        val v = this[key] ?: return ""
        if (v is JsonNull) return ""
        return (v as? JsonPrimitive)?.content.orEmpty()
    }

    private fun JsonObject.intOr(key: String, default: Int): Int =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }
            ?.content?.trim()?.toIntOrNull() ?: default

    private fun JsonObject.longOr(key: String, default: Long): Long =
        (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }
            ?.content?.trim()?.toLongOrNull() ?: default
}
