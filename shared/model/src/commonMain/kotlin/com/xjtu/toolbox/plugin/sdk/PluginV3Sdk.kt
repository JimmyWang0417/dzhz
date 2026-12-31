package com.xjtu.toolbox.plugin.sdk

import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Pure-Kotlin cross-platform plugin author SDK (no platform UI/framework imports). */
interface CrossPlatformPluginEntry {
    fun create(context: CrossPlatformPluginContext): CrossPlatformPlugin
}

interface CrossPlatformPlugin {
    fun pages(): List<CrossPlatformPluginPage>

    /**
     * Optional per-session page factory. When returning a non-null instance, each session owns
     * its own page state and lifecycle; returning `null` falls back to [pages].
     */
    fun createPage(pageId: String, sessionId: String): CrossPlatformPluginPage? = null

    fun tools(): List<CrossPlatformPluginTool> = emptyList()
    fun onReminderElapsed(endsAtMs: Long) {}
}

abstract class CrossPlatformPluginPage {
    abstract fun id(): String

    open fun title(): String = ""

    /** Returns a serialized v3 UiNode JSON tree. */
    abstract fun render(): String

    open fun onAction(actionId: String, value: String?) {}

    /**
     * Action handler carrying the host-assigned monotonic [seq].
     * Defaults to delegating to [onAction] `(actionId, value)` for existing plugin subclasses.
     */
    open fun onAction(actionId: String, value: String?, seq: Long) {
        onAction(actionId, value)
    }

    open fun onBack(): Boolean = false

    open fun onStart() {}

    open fun onResume() {}

    open fun onPause() {}

    open fun onStop() {}

    open fun onDestroy() {}

    private val invalidatorLock = Any()
    private val invalidators = mutableMapOf<String, (Long?) -> Unit>()
    private var legacyInvalidator: (() -> Unit)? = null

    /**
     * Attaches a legacy single invalidator slot (isolated from per-session invalidators).
     * Prefer [attachInvalidator]`(sessionId, fn)` for multi-session hosts.
     */
    fun attachInvalidator(fn: (() -> Unit)?) {
        synchronizedBlock(invalidatorLock) {
            legacyInvalidator = fn
        }
    }

    /**
     * Registers or removes (`fn == null`) a per-session invalidator keyed by [sessionId].
     * Concurrent sessions never overwrite or clear each other's invalidators.
     */
    fun attachInvalidator(sessionId: String, fn: ((seq: Long?) -> Unit)?) {
        synchronizedBlock(invalidatorLock) {
            if (fn == null) {
                invalidators.remove(sessionId)
            } else {
                invalidators[sessionId] = fn
            }
        }
    }

    internal fun detachInvalidatorIfSame(sessionId: String, fn: (Long?) -> Unit) {
        synchronizedBlock(invalidatorLock) {
            if (invalidators[sessionId] === fn) {
                invalidators.remove(sessionId)
            }
        }
    }

    /**
     * Requests a re-render for attached sessions.
     * Pass the triggering action's [seq] for asynchronous invalidations so hosts can preserve ordering.
     */
    protected fun invalidate(seq: Long? = null) {
        val (sessionCallbacks, legacy) = synchronizedBlock(invalidatorLock) {
            invalidators.values.toList() to legacyInvalidator
        }
        legacy?.invoke()
        for (callback in sessionCallbacks) {
            callback(seq)
        }
    }
}

interface CrossPlatformPluginTool {
    fun name(): String
    fun execute(argsJson: String): String
}

interface CrossPlatformPluginContext {
    val pluginId: String
    val hostVersionCode: Int
    val platform: String
    val isDarkTheme: Boolean
    val primaryColor: Int

    fun hasCapability(capId: String): Boolean

    suspend fun invokeCapability(
        capId: String,
        method: String,
        argsJson: String = "{}",
        inUserGesture: Boolean = false,
    ): String

    suspend fun readStorage(key: String): String?

    suspend fun writeStorage(key: String, value: String): Boolean

    suspend fun syncReminder(
        nextJson: String?,
        completedJson: String? = null,
        dismiss: Boolean = false,
    ): Boolean

    suspend fun setFocusUntilMs(untilMs: Long?): Boolean

    suspend fun schoolTool(name: String, argsJson: String = "{}"): String

    suspend fun currentUserProfile(): String

    suspend fun siteRequest(
        siteId: String,
        method: String,
        url: String,
        headersJson: String = "{}",
        body: String? = null,
    ): String

    suspend fun openPackageFile(path: String): ByteArray?

    fun toast(message: String)

    fun log(message: String)

    suspend fun openHostPage(routeId: String): String = invokeCapability(
        capId = "cap.nav_page",
        method = "open",
        argsJson = buildJsonObject {
            put("route", routeId)
            put("routeId", routeId)
        }.toString(),
        inUserGesture = true,
    )

    suspend fun openCampusBrowser(url: String): String = invokeCapability(
        capId = "cap.campus_browser",
        method = "open",
        argsJson = buildJsonObject { put("url", url) }.toString(),
        inUserGesture = true,
    )

    suspend fun convertWebVpnUrl(url: String, decode: Boolean = false): String = invokeCapability(
        capId = "cap.webvpn_url",
        method = if (decode) "decode" else "encode",
        argsJson = buildJsonObject { put("url", url) }.toString(),
    )

    suspend fun pinyinFilter(query: String, candidatesJson: String): String = invokeCapability(
        capId = "cap.pinyin_search",
        method = "searchRanked",
        argsJson = buildJsonObject {
            put("query", query)
            val parsed = runCatching { Json.parseToJsonElement(candidatesJson) }.getOrNull()
            if (parsed is JsonArray) {
                put("items", parsed)
            } else {
                put("itemsJson", candidatesJson)
            }
        }.toString(),
    )

    suspend fun parseHtmlText(html: String): String = invokeCapability(
        capId = "cap.html_parse",
        method = "extractText",
        argsJson = buildJsonObject { put("html", html) }.toString(),
    )

    suspend fun campusWalkingRoute(from: String, to: String): String = invokeCapability(
        capId = "cap.campus_map",
        method = "route",
        argsJson = buildJsonObject {
            put("from", from)
            put("to", to)
        }.toString(),
    )

    suspend fun campusTimeInfo(): String = invokeCapability(
        capId = "core.campus_time",
        method = "now",
        argsJson = "{}",
    )

    suspend fun handoffToAgent(prompt: String): String = invokeCapability(
        capId = "cap.agent_handoff",
        method = "open",
        argsJson = buildJsonObject { put("prompt", prompt) }.toString(),
        inUserGesture = true,
    )

    suspend fun readBundledGuide(query: String = ""): String = invokeCapability(
        capId = "cap.bundled_guide",
        method = if (query.isBlank()) "read" else "search",
        argsJson = if (query.isBlank()) "{}" else buildJsonObject { put("query", query) }.toString(),
    )

    suspend fun listTodos(): String = invokeCapability(
        capId = "cap.self_todo",
        method = "list",
        argsJson = "{}",
    )

    suspend fun buildCalendarIcs(
        title: String,
        startMs: Long,
        endMs: Long,
        location: String = "",
        notes: String = "",
    ): String = invokeCapability(
        capId = "cap.calendar_draft",
        method = "buildIcs",
        argsJson = buildJsonObject {
            put("title", title)
            put("startMs", startMs)
            put("endMs", endMs)
            put("location", location)
            put("notes", notes)
        }.toString(),
    )
}

/**
 * Adapts a [CrossPlatformPluginEntry] to the `js-v1` host wire protocol
 * (`openPage`, `renderJson`, `onAction`, `onBack`, `onLifecycle`, `executeTool`, `onReminderElapsed`, `close`).
 */
class CrossPlatformJsHarness(
    private val entry: CrossPlatformPluginEntry,
    private val context: CrossPlatformPluginContext,
    private val onInvalidate: (sessionId: String, appliedSeq: Long) -> Unit = { _, _ -> },
) {
    private class SessionEntry(
        val page: CrossPlatformPluginPage,
        var lastSeq: Long = 0L,
        var invalidator: ((Long?) -> Unit)? = null,
    )

    private val lock = Any()
    private var pluginInstance: CrossPlatformPlugin? = null
    private val sessions = mutableMapOf<String, SessionEntry>()
    private var closed = false

    private fun plugin(): CrossPlatformPlugin = synchronizedBlock(lock) {
        check(!closed) { "harness_closed" }
        pluginInstance ?: entry.create(context).also { pluginInstance = it }
    }

    private fun requireSession(sessionId: String): SessionEntry = synchronizedBlock(lock) {
        check(!closed) { "harness_closed" }
        sessions[sessionId] ?: throw IllegalStateException("unknown_session:$sessionId")
    }

    fun openPage(pageId: String, sessionId: String) {
        val p = plugin()
        val page = p.createPage(pageId, sessionId)
            ?: p.pages().firstOrNull { it.id() == pageId }
            ?: throw IllegalArgumentException("unknown_page:$pageId")
        val session = SessionEntry(page)
        val callback: (Long?) -> Unit = { requestedSeq ->
            val seqToEmit = synchronizedBlock(lock) {
                if (closed || sessions[sessionId] !== session) return@synchronizedBlock null
                when {
                    requestedSeq == null -> session.lastSeq
                    requestedSeq < session.lastSeq -> return@synchronizedBlock null
                    requestedSeq > session.lastSeq -> session.lastSeq
                    else -> requestedSeq
                }
            }
            if (seqToEmit != null) {
                onInvalidate(sessionId, seqToEmit)
            }
        }
        session.invalidator = callback
        val (previous, shouldDestroyPrevious) = synchronizedBlock(lock) {
            check(!closed) { "harness_closed" }
            val prev = sessions.put(sessionId, session)
            val destroyPrev = prev != null && sessions.values.none { it.page === prev.page }
            prev to destroyPrev
        }
        if (previous != null) {
            previous.invalidator?.let { previous.page.detachInvalidatorIfSame(sessionId, it) }
            if (shouldDestroyPrevious) {
                previous.page.onDestroy()
            }
        }
        page.attachInvalidator(sessionId, callback)
        val stillAttached = synchronizedBlock(lock) {
            !closed && sessions[sessionId] === session
        }
        if (!stillAttached) {
            page.detachInvalidatorIfSame(sessionId, callback)
        }
    }

    fun renderJson(sessionId: String): String = requireSession(sessionId).page.render()

    fun onAction(sessionId: String, seq: Long, actionId: String, value: String? = null): String {
        val (page, shouldDispatch) = synchronizedBlock(lock) {
            check(!closed) { "harness_closed" }
            val session = sessions[sessionId] ?: throw IllegalStateException("unknown_session:$sessionId")
            if (seq < session.lastSeq) {
                session.page to false
            } else {
                session.lastSeq = seq
                session.page to true
            }
        }
        if (shouldDispatch) {
            page.onAction(actionId, value, seq)
        }
        return page.render()
    }

    fun onBack(sessionId: String): Boolean = requireSession(sessionId).page.onBack()

    fun onLifecycle(sessionId: String, event: String) {
        if (event == "destroy") {
            val (removed, shouldDestroy) = synchronizedBlock(lock) {
                val entry = sessions.remove(sessionId) ?: return@synchronizedBlock null to false
                val noOtherRefs = sessions.values.none { it.page === entry.page }
                entry to noOtherRefs
            }
            if (removed == null) return
            removed.invalidator?.let { removed.page.detachInvalidatorIfSame(sessionId, it) }
            if (shouldDestroy) {
                removed.page.onDestroy()
            }
            return
        }
        val page = requireSession(sessionId).page
        when (event) {
            "start" -> page.onStart()
            "resume" -> page.onResume()
            "pause" -> page.onPause()
            "stop" -> page.onStop()
            else -> throw IllegalArgumentException("unknown_lifecycle_event:$event")
        }
    }

    fun executeTool(name: String, argsJson: String): String {
        val tool = plugin().tools().firstOrNull { it.name() == name }
            ?: return """{"ok":false,"error":"unknown_tool"}"""
        return tool.execute(argsJson)
    }

    fun onReminderElapsed(endsAtMs: Long) {
        plugin().onReminderElapsed(endsAtMs)
    }

    fun close() {
        val entries = synchronizedBlock(lock) {
            if (closed) return@synchronizedBlock emptyList()
            closed = true
            sessions.entries.map { (id, entry) -> id to entry }.also { sessions.clear() }
        }
        val destroyedPages = mutableListOf<CrossPlatformPluginPage>()
        for ((sessionId, entry) in entries) {
            runCatching {
                entry.invalidator?.let { entry.page.detachInvalidatorIfSame(sessionId, it) }
            }
            if (destroyedPages.none { it === entry.page }) {
                destroyedPages += entry.page
                runCatching {
                    entry.page.onDestroy()
                }
            }
        }
    }
}
