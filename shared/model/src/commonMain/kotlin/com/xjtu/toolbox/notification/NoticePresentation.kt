package com.xjtu.toolbox.notification

import com.xjtu.toolbox.agent.AgentAnthropicFormat
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentResponsesFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

/** The same batch drives the collapsed text, expanded list and the explicit draft action. */
class NoticePresentation private constructor(
    val shown: List<Notification>,
    val count: Int,
    tags: Map<String, String>,
) {
    private fun label(item: Notification, tags: Map<String, String>) =
        NoticeAiTags.decorate(noticeShortTitle(item.title, source = item.source), tags[item.link])

    val title = if (count == 1) shown.first().source.displayName else "教务通知"
    val text = if (count == 1) label(shown.first(), tags) else "$count 条新通知"
    /** 只有一条时展开看的完整标题；多条为 null，展开看 [lines]。 */
    val fullText = if (count == 1) NoticeAiTags.decorate(shown.first().title, tags[shown.first().link]) else null
    val lines = shown.map { "${it.source.displayName}  ${label(it, tags)}" }
    val singleLink = shown.singleOrNull()?.link?.takeIf { it.startsWith("http") }
    val inboxIds = shown.map { "notice:${it.link}" }

    companion object {
        const val ID = 3101
        const val MAX_SHOWN = 5
        const val ASK = "问小岱"
        fun from(items: List<Notification>, tags: Map<String, String> = emptyMap()): NoticePresentation? =
            if (items.isEmpty()) null else NoticePresentation(items.take(MAX_SHOWN), items.size, tags)
    }
}

/** Only the selected wire format and model affect the payload. No profile, history or tools. */
object NoticeLabelRequest {
    suspend fun labels(
        items: List<Notification>,
        config: AgentConfig,
        allowed: () -> Boolean,
        send: suspend (JsonObject) -> String,
    ): Map<String, String> {
        if (items.isEmpty() || !allowed()) return emptyMap()
        val shown = items.take(NoticePresentation.MAX_SHOWN)
        val messages = buildJsonArray {
            addJsonObject { put("role", "system"); put("content", NoticeAiTags.INSTRUCTION) }
            addJsonObject { put("role", "user"); put("content", NoticeAiTags.input(shown)) }
        }
        val format = AgentConfig(provider = config.provider, model = config.effectiveModel,
            apiFormat = config.effectiveApiFormat, thinkingEnabled = false)
        val body = when (format.effectiveApiFormat) {
            AgentConfig.API_RESPONSES -> AgentResponsesFormat.request(format, messages, null)
            AgentConfig.API_ANTHROPIC -> AgentAnthropicFormat.request(
                format, messages, emptyList(), emptyList(), serverSearch = false, allowTools = false,
            )
            else -> buildJsonObject {
                put("model", format.effectiveModel)
                put("stream", true)
                put("messages", messages)
            }
        }
        return try {
            val raw = withTimeoutOrNull(20_000L) {
                currentCoroutineContext().ensureActive()
                if (allowed()) send(body) else null
            } ?: return emptyMap()
            currentCoroutineContext().ensureActive()
            if (!allowed()) emptyMap() else NoticeAiTags.parse(Json.parseToJsonElement(raw).jsonObject, shown)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }
}

/** Scoped to one session and accessed on the UI thread. Neither links nor titles go into the intent. */
class NoticeActions(private val token: () -> String) {
    class Target internal constructor(val batch: NoticePresentation, val click: String, val ask: String)
    private var pending: Target? = null

    fun prepare(base: String, batch: NoticePresentation): Target =
        Target(batch, "$base?ref=${token()}", "$base?ref=${token()}")

    fun replace(target: Target?) { pending = target }

    fun consume(uri: String): Target? {
        val target = pending ?: return null
        if (uri != target.click && uri != target.ask) return null
        pending = null
        return target
    }
}
