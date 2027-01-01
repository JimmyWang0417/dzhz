package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlin.time.Clock

/** Only application-private paths owned by the supplied account may be accessed. */
interface AgentSessionFiles {
    fun names(): List<String>
    fun modifiedAt(name: String): Long?
    fun read(name: String): String?
    fun replace(name: String, contents: String)
    fun remove(name: String)
    fun removeImage(path: String)
    fun <T> editIndexRows(fallback: () -> T, edit: CollectionRows.Editor.() -> T): T = fallback()
}

/** Shared index, crash recovery and message ownership for the existing conversation files. */
class AgentFileSessions(
    private val files: AgentSessionFiles,
    private val newId: () -> String,
    private val storedForm: (StoredConversation) -> StoredConversation = { it },
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : AgentSessionPersistence {
    /** 全部会话，按最近更新降序。正文写成了、索引没写成的会话（上次写到一半空间满了）在这里补回索引。 */
    override fun list(): List<AgentSession> = synchronizedBlock(storeLock) {
        val index = readIndex()
        val known = index.mapTo(HashSet()) { it.id }
        val orphans = files.names()
            .mapNotNull { name ->
                if (name.startsWith(CONVO_PREFIX) && name.endsWith(JSON_SUFFIX)) {
                    name.removePrefix(CONVO_PREFIX).removeSuffix(JSON_SUFFIX).takeIf { it !in known }
                } else null
            }
            .filter(::isValidSessionId)
            .mapNotNull { id ->
                val convo = load(id) ?: return@mapNotNull null
                val modified = files.modifiedAt(convoName(id)) ?: now()
                val first = convo.messages.firstOrNull { it.role == "user" }?.content.orEmpty()
                AgentSession(id, sanitizeAgentTitle(first, AGENT_SESSION_DEFAULT_TITLE), modified, modified, empty = convo.isEmpty())
            }
        val all = if (orphans.isEmpty()) index else (index + orphans).also { recovered ->
            runCatching {
                files.editIndexRows({ writeIndex(recovered) }) {
                    orphans.forEach { upsert(emptyList(), AppJson.encodeToJsonElement(it)) }
                }
            }
        }
        all.sortedByDescending { it.updatedAt }
    }

    /** 新建空会话并登记。 */
    override fun create(title: String): AgentSession = synchronizedBlock(storeLock) {
        val now = now()
        val session = AgentSession(newId(), sanitizeAgentTitle(title, AGENT_SESSION_DEFAULT_TITLE), now, now, empty = true)
        writeConvo(session.id, StoredConversation())
        files.editIndexRows({ writeIndex(readIndex() + session) }) {
            upsert(emptyList(), AppJson.encodeToJsonElement(session))
        }
        session
    }

    override fun rename(id: String, title: String, lock: Boolean, ai: Boolean): Unit = synchronizedBlock(storeLock) {
        val now = now()
        val change: (AgentSession) -> AgentSession = {
            it.copy(title = sanitizeAgentTitle(title, AGENT_SESSION_DEFAULT_TITLE), updatedAt = now, locked = lock, aiTitled = ai)
        }
        files.editIndexRows({ writeIndex(readIndex().map { if (it.id == id) change(it) else it }) }) {
            updateIndexRows(id, change)
        }
    }

    override fun canAiRetitle(id: String): Boolean = synchronizedBlock(storeLock) {
        findIndex(id)?.let { !it.locked || it.aiTitled } ?: false
    }

    override fun delete(id: String): Unit = synchronizedBlock(storeLock) {
        // 发给模型的照片跟着会话走，但仅允许删除位于附件图片目录内的文件，防止恶意存档诱导删除任意路径
        load(id)?.messages?.flatMap { it.images.orEmpty() }?.forEach { path ->
            runCatching { files.removeImage(path) }
        }
        files.editIndexRows({ writeIndex(readIndex().filterNot { it.id == id }) }) {
            delete(emptyList(), CollectionRows.id(id))
        }
        if (isValidSessionId(id)) files.remove(convoName(id))
    }

    override fun load(id: String): StoredConversation? = synchronizedBlock(storeLock) {
        if (!isValidSessionId(id)) return@synchronizedBlock null
        runCatching { files.read(convoName(id))?.let { AppJson.decodeFromString<StoredConversation>(it) } }.getOrNull()
    }

    /** 保存会话内容，并把 title/updatedAt 同步进 index（不存在则补登记）。保留已有 locked 标志。 */
    override fun save(id: String, convo: StoredConversation, title: String): Unit = synchronizedBlock(storeLock) {
        require(isValidSessionId(id)) { "非法会话 id：$id" }
        // 正文先写；它没写成就不动索引（不会出现新标题配旧正文）
        val saved = storedForm(convo)
        writeConvo(id, saved)
        val now = now()
        val empty = saved.isEmpty()
        val cleanTitle = sanitizeAgentTitle(title, AGENT_SESSION_DEFAULT_TITLE)
        val newEntry = AgentSession(id, cleanTitle, now, now, empty = empty)
        val change: (AgentSession) -> AgentSession = {
            it.copy(title = if (it.locked) it.title else cleanTitle, updatedAt = now, empty = empty)
        }
        files.editIndexRows(fallback = {
            val index = readIndex()
            writeIndex(if (index.any { it.id == id }) index.map { if (it.id == id) change(it) else it }
                else index + newEntry)
        }) {
            if (!updateIndexRows(id, change)) upsert(emptyList(), AppJson.encodeToJsonElement(newEntry))
        }
    }

    /** 当前标题是否已锁定（用于 ViewModel 决定是否自动改标题）。 */
    override fun isLocked(id: String): Boolean = synchronizedBlock(storeLock) { findIndex(id)?.locked == true }

    private fun findIndex(id: String): AgentSession? = runCatching {
        files.editIndexRows({ readIndex().firstOrNull { it.id == id } }) {
            find(emptyList(), CollectionRows.id(id)).firstOrNull()?.let { AppJson.decodeFromJsonElement<AgentSession>(it) }
        }
    }.getOrNull()

    private fun CollectionRows.Editor.updateIndexRows(id: String, change: (AgentSession) -> AgentSession): Boolean {
        var found = false
        update(emptyList(), CollectionRows.id(id)) { old ->
            found = true
            val next = change(AppJson.decodeFromJsonElement<AgentSession>(old))
            val updated = AppJson.encodeToJsonElement(next) as JsonObject
            JsonObject(old as JsonObject + updated)
        }
        return found
    }

    /** 同一把锁里读-改-写一个会话：后台追加消息（推送记录）与前台写盘不互相覆盖。 */
    override fun update(id: String, title: String, lockTitle: Boolean, transform: (StoredConversation) -> StoredConversation): Unit =
        synchronizedBlock(storeLock) {
            save(id, transform(load(id) ?: StoredConversation()), title)
            if (lockTitle && !isLocked(id)) rename(id, title, lock = true)
        }

    private fun readIndex(): List<AgentSession> =
        runCatching { files.read(INDEX_FILE)?.let { AppJson.decodeFromString<List<AgentSession>>(it) } }
            .getOrNull().orEmpty()

    private fun writeIndex(list: List<AgentSession>) {
        files.replace(INDEX_FILE, AppJson.encodeToString(list))
    }

    private fun writeConvo(id: String, convo: StoredConversation) {
        require(isValidSessionId(id)) { "非法会话 id：$id" }
        files.replace(convoName(id), AppJson.encodeToString(convo))
    }

    private fun StoredConversation.isEmpty() = messages.isEmpty() && llmHistory.trim().let { it.isEmpty() || it == "[]" }

    companion object {
        private const val INDEX_FILE = "index.json"
        private const val CONVO_PREFIX = "convo_"
        private const val JSON_SUFFIX = ".json"
        private val validId = Regex("^[A-Za-z0-9_-]+$")
        private val storeLock = Any()

        fun isValidSessionId(id: String): Boolean = validId.matches(id)

        private fun convoName(id: String): String = CONVO_PREFIX + id + JSON_SUFFIX
    }
}
