package com.xjtu.toolbox.notification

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
        NoticeAiTags.decorate(item.title, tags[item.link])

    val title = if (count == 1) shown.first().source.displayName else "教务通知"
    val text = if (count == 1) label(shown.first(), tags) else "$count 条新通知"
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

/** A restricted Chat Completions request. This path has no profile, history or tool inputs. */
object NoticeLabelRequest {
    suspend fun labels(
        items: List<Notification>,
        model: String,
        allowed: () -> Boolean,
        send: suspend (String) -> String,
    ): Map<String, String> {
        if (items.isEmpty() || !allowed()) return emptyMap()
        val shown = items.take(NoticePresentation.MAX_SHOWN)
        val body = buildJsonObject {
            put("model", model)
            put("stream", true)
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", NoticeAiTags.INSTRUCTION) }
                addJsonObject { put("role", "user"); put("content", NoticeAiTags.input(shown)) }
            }
        }
        return try {
            val raw = withTimeoutOrNull(20_000L) {
                currentCoroutineContext().ensureActive()
                if (allowed()) send(body.toString()) else null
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
