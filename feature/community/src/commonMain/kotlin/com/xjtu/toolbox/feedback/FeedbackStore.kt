package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.platform.AnonymousId
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.secureRandomInt
import com.xjtu.toolbox.util.AppJson
import kotlin.time.Clock
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** 反馈的本地账本。 */
open class FeedbackStore(private val preferencesName: String) {

    /** `by lazy`：Android 的 `keyValueStore` 要等 `initAndroidPlatform` 交进 `Context`。 */
    private val store by lazy { keyValueStore(preferencesName) }

    /** 匿名标识，用来把同一个人的多条反馈串起来，不含学号。 */
    fun anonId(): String = AnonymousId.get()

    /** 工单号：10 位大写十六进制。 */
    fun newTicket(): String = "T" + randomHex(10).uppercase()

    /**
     * 「我提过的」工单，最新在前。
     *
     * 版本评价不算工单（后台只确认已读、不回复），旧版本记在本地的那些（分类 `版本评价`）在这里滤掉；
     * 下一次 [addTicket] 重写账本时它们也就不再存。
     */
    fun tickets(): List<Ticket> {
        val raw = store.getString(K_TICKETS) ?: return emptyList()
        val arr = runCatching { AppJson.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            Ticket(
                id = o.text("id"),
                category = o.text("category"),
                content = o.text("content"),
                createdAt = o.text("at").toLongOrNull() ?: 0L,
            )
        }.filterNot { it.category.trim().startsWith(VERSION_RATING) }
            .sortedByDescending { it.createdAt }
    }

    /** 不设上限：这是用户查回复的唯一地方，删掉旧的等于把回复一起丢了。 */
    fun addTicket(ticket: Ticket) {
        fun Ticket.asJson() = buildJsonObject {
            put("id", id)
            put("category", category)
            put("content", content)
            put("at", createdAt)
        }
        val first = ticket.asJson()
        if (prependTicket?.invoke(preferencesName, ticket.id, first.toString()) == true) return
        val arr = buildJsonArray {
            add(first)
            tickets().forEach { add(it.asJson()) }
        }
        store.putString(K_TICKETS, arr.toString())
    }

    /**
     * 已读过的回复：存「工单号#回复内容的指纹」，回复内容变了（开发者补了一句）就重新算新回复。
     * 只有看过「我的反馈」页签才记已读。
     */
    fun unread(replies: Map<String, FeedbackReply>): Set<String> {
        val read = store.getStringSet(K_READ).orEmpty()
        return replies.filter { (id, r) -> readKey(id, r) !in read }.keys
    }

    fun markRead(replies: Map<String, FeedbackReply>) {
        if (replies.isEmpty()) return
        store.putStringSet(K_READ, store.getStringSet(K_READ).orEmpty() + replies.map { (id, r) -> readKey(id, r) })
    }

    private fun readKey(id: String, reply: FeedbackReply) = "$id#${reply.text.hashCode()}"

    /** 写了一半的反馈：退出页面不丢，发出去才清掉。 */
    var draft: String
        get() = store.getString(K_DRAFT).orEmpty()
        set(value) = store.putString(K_DRAFT, value)

    /** 反馈页顶上「盒子做什么」那张说明关掉过没有。 */
    var scopeNoticeClosed: Boolean
        get() = store.getString(K_SCOPE_CLOSED) == "1"
        set(value) = store.putString(K_SCOPE_CLOSED, if (value) "1" else "0")

    /** 上次拉到的回复：进页面先拿它画，新的到了再换。 */
    fun cachedReplies(): Map<String, FeedbackReply> {
        val raw = store.getString(K_REPLY_CACHE) ?: return emptyMap()
        val obj = runCatching { AppJson.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyMap()
        return buildMap {
            obj.keys.forEach { k ->
                val o = obj[k] as? JsonObject ?: return@forEach
                put(k, FeedbackReply(o.text("text"), o.text("time"), o.text("by"), feedbackHistoryOf(o["history"])))
            }
        }
    }

    fun cacheReplies(replies: Map<String, FeedbackReply>) {
        val obj = buildJsonObject {
            replies.forEach { (k, v) ->
                put(k, buildJsonObject {
                    put("text", v.text)
                    put("time", v.time)
                    put("by", v.by)
                    put("history", AppJson.encodeToJsonElement(v.history))
                })
            }
        }
        store.putString(K_REPLY_CACHE, obj.toString())
    }

    fun cachedPublicQa(): List<FeedbackPublicQa> {
        val raw = store.getString(K_PUBLIC_QA) ?: return emptyList()
        val arr = runCatching { AppJson.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val q = o.text("q")
            val a = o.text("a")
            if (q.isBlank() || a.isBlank()) null else FeedbackPublicQa(q, a, o.text("c"), o.text("b"))
        }
    }

    fun cachePublicQa(items: List<FeedbackPublicQa>) {
        val arr = buildJsonArray {
            items.forEach {
                add(buildJsonObject { put("q", it.question); put("a", it.answer); put("c", it.category); put("b", it.by) })
            }
        }
        store.putString(K_PUBLIC_QA, arr.toString())
    }


    // ---- 定点弹问卷的节流 ----

    /** 是否该弹一次轻量评价。 */
    fun shouldPrompt(versionCode: Int, usageCount: Int, isConfigured: Boolean): Boolean {
        if (!isConfigured) return false
        // 新版本装上满几天再问：刚升级时用户还没用过，也免得和更新日志叠着弹
        val seen = store.getString(K_VERSION_SEEN)?.split(':')
        if (seen?.firstOrNull()?.toIntOrNull() != versionCode) {
            store.putString(K_VERSION_SEEN, "$versionCode:${now()}")
            return false
        }
        if (now() - (seen.getOrNull(1)?.toLongOrNull() ?: 0L) < MIN_VERSION_AGE_MS) return false
        if (usageCount < MIN_USAGE) return false
        if (store.getString(K_PROMPT_DONE)?.toIntOrNull() == versionCode) return false
        val last = store.getString(K_PROMPT_AT)?.toLongOrNull() ?: 0L
        return now() - last >= MIN_GAP_MS
    }

    /** 弹过就记账，无论用户是填了还是划走——划走也是一种回答。 */
    fun markPrompted(versionCode: Int) {
        store.putString(K_PROMPT_AT, now().toString())
        store.putString(K_PROMPT_DONE, versionCode.toString())
    }


    data class Ticket(
        val id: String,
        val category: String,
        val content: String,
        val createdAt: Long,
    )

    /** 键值缝只有字符串一档，`Long`/`Int` 存成字符串。 */
    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    /** 与本机时间无关的随机串（[secureRandomInt] 是三端都有的那条缝）。 */
    private fun randomHex(length: Int): String =
        buildString(length) {
            repeat(length) { append(HEX[secureRandomInt(HEX.length)]) }
        }


    /** 取字段：缺字段、JSON null 都当空串。 */
    private fun JsonObject.text(key: String): String {
        val v = this[key] ?: return ""
        if (v is JsonNull) return ""
        return (v as? JsonPrimitive)?.content.orEmpty()
    }

    /** 反馈的四类。旧版的「功能坏了 / 有点难用 / 想要新功能」归进来，认不出的算「其他」。 */
    val CATEGORIES = listOf("有bug", "待改进", "新点子", "其他") // l10n-ignore

    fun normalizeCategory(raw: String): String = when (raw.trim()) {
        in CATEGORIES -> raw.trim()
        "功能坏了" -> "有bug" // l10n-ignore
        "有点难用" -> "待改进" // l10n-ignore
        "想要新功能" -> "新点子" // l10n-ignore
        else -> "其他" // l10n-ignore
    }
    companion object : FeedbackStore("feedback") {
        val demo = FeedbackStore("feedback_demo")
        private const val K_TICKETS = "tickets"
        /** 版本评价的分类前缀，见 [tickets]。 */
        const val VERSION_RATING = "版本评价" // l10n-ignore
        /** 仅支持按行存储的宿主安装。旧格式需要清理时返回 false，沿用原有过滤规则。 */
        @kotlin.concurrent.Volatile
        var prependTicket: ((store: String, id: String, payload: String) -> Boolean)? = null
        private const val K_READ = "read_replies"
        private const val K_PROMPT_AT = "prompt_last_at"
        private const val K_PROMPT_DONE = "prompt_done_version"
        private const val K_REPLY_CACHE = "reply_cache"
        private const val K_PUBLIC_QA = "public_qa"
        private const val K_DRAFT = "draft"
        private const val K_SCOPE_CLOSED = "scope_notice_closed"
        private const val MIN_USAGE = 8
        private const val MIN_GAP_MS = 14L * 24 * 60 * 60 * 1000
        private const val MIN_VERSION_AGE_MS = 3L * 24 * 60 * 60 * 1000
        private const val K_VERSION_SEEN = "prompt_version_seen"
        private const val HEX = "0123456789abcdef"
    }
}
