// l10n-ignore-file
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.dataFilesDir
import com.xjtu.toolbox.util.AppJson
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Agent 多会话持久化存储。
 *
 * 存放于 `filesDir/agent_sessions<账号后缀>/`（非 cache，避免被系统清理）：
 *   - `index.json`        —— 全部会话元数据（抽屉列表用，快速加载）
 *   - `convo_{id}.json`   —— 单个会话的消息与 LLM 历史
 *
 * Android 宿主可接管索引；正文和孤立会话恢复仍使用原文件。
 *
 * 根目录走 [dataFilesDir] 缝（可由宿主另传）；目录名、文件名、JSON 字段不能改，否则老会话读不回来。
 */
class AgentSessionStore(
    /** 数据根目录（**每次调用重新解析**，默认取本端的 `dataFilesDir()`）。 */
    private val rootDirOf: () -> File = { dataFilesDir() },
    /** 额外的附件图片目录（桌面端附件图落在缓存目录，可在此追加，删除会话时仅允许删除这些图片目录内的文件）。 */
    private val extraImageDirsOf: () -> List<File> = { emptyList() },
    private val suffixOf: () -> String = AccountContext::safeSuffix,
) : AgentSessionPersistence {
    override fun pinned(): AgentSessionPersistence {
        val suffix = suffixOf()
        val images = extraImageDirsOf()
        return AgentSessionStore(rootDirOf, { images }, { suffix })
    }

    /** 当前账号命名空间下的会话目录，每次调用动态解析以响应账号切换。 */
    private val dir: File
        get() = File(rootDirOf(), "agent_sessions" + suffixOf()).apply { mkdirs() }
    private val indexFile: File
        get() = File(dir, "index.json")
    private val allowedImageDirs: List<File>
        get() = listOf(File(rootDirOf(), "agent_images" + suffixOf())) + extraImageDirsOf()

    override fun forCurrentAccount(): AgentSessionPersistence {
        val root = rootDirOf()
        val suffix = suffixOf()
        val images = extraImageDirsOf().toList()
        return AgentSessionStore({ root }, { images }, { suffix })
    }

    /** 全部会话，按最近更新降序。正文写成了、索引没写成的会话（上次写到一半空间满了）在这里补回索引。 */
    override fun list(): List<AgentSession> = synchronized(storeLock) {
        val index = readIndex()
        val known = index.mapTo(HashSet()) { it.id }
        val orphans = dir.listFiles().orEmpty()
            .mapNotNull { f -> f.name.removePrefix("convo_").removeSuffix(".json").takeIf { f.name.startsWith("convo_") && f.name.endsWith(".json") && it !in known } }
            .filter(::isValidSessionId)
            .mapNotNull { id ->
                val convo = load(id) ?: return@mapNotNull null
                val modified = convoFile(id)?.lastModified() ?: System.currentTimeMillis()
                val first = convo.messages.firstOrNull { it.role == "user" }?.content.orEmpty()
                AgentSession(id, sanitizeAgentTitle(first, DEFAULT_TITLE), modified, modified, empty = convo.isEmpty())
            }
        val all = if (orphans.isEmpty()) index else (index + orphans).also { runCatching { writeIndex(it) } }
        all.sortedByDescending { it.updatedAt }
    }

    /** 新建空会话并登记。 */
    override fun create(title: String): AgentSession = synchronized(storeLock) {
        val now = System.currentTimeMillis()
        val session = AgentSession(UUID.randomUUID().toString(), sanitizeAgentTitle(title, DEFAULT_TITLE), now, now, empty = true)
        writeConvo(session.id, StoredConversation())
        writeIndex(readIndex() + session)
        return session
    }

    override fun rename(id: String, title: String, lock: Boolean, ai: Boolean): Unit = synchronized(storeLock) {
        val now = System.currentTimeMillis()
        writeIndex(readIndex().map {
            if (it.id == id) it.copy(title = sanitizeAgentTitle(title, DEFAULT_TITLE), updatedAt = now, locked = lock, aiTitled = ai) else it
        })
    }

    override fun canAiRetitle(id: String): Boolean = synchronized(storeLock) {
        readIndex().firstOrNull { it.id == id }?.let { !it.locked || it.aiTitled } ?: false
    }

    override fun delete(id: String): Unit = synchronized(storeLock) {
        // 发给模型的照片跟着会话走，但仅允许删除位于附件图片目录内的文件，防止恶意存档诱导删除任意路径
        val imageDirs = allowedImageDirs
        load(id)?.messages?.flatMap { it.images.orEmpty() }?.forEach { path ->
            runCatching {
                val file = File(path)
                if (file.isFile && isWithinAllowedDirs(file, imageDirs)) {
                    file.delete()
                }
            }
        }
        writeIndex(readIndex().filterNot { it.id == id })
        convoFile(id)?.delete()
    }

    override fun load(id: String): StoredConversation? = synchronized(storeLock) {
        val f = convoFile(id) ?: return null
        if (!f.exists()) return null
        return runCatching { AppJson.decodeFromString<StoredConversation>(f.readText()) }.getOrNull()
    }

    /** 保存会话内容，并把 title/updatedAt 同步进 index（不存在则补登记）。保留已有 locked 标志。 */
    override fun save(id: String, convo: StoredConversation, title: String): Unit = synchronized(storeLock) {
        require(isValidSessionId(id)) { "非法会话 id：$id" }
        // 正文先写；它没写成就不动索引（不会出现新标题配旧正文）
        writeConvo(id, convo)
        val now = System.currentTimeMillis()
        val idx = readIndex()
        val empty = convo.isEmpty()
        val newIdx = if (idx.any { it.id == id })
            // 锁定的标题（用户改过、AI 起过）不被首条消息截出来的标题覆盖
            idx.map { if (it.id == id) it.copy(title = if (it.locked) it.title else sanitizeAgentTitle(title, DEFAULT_TITLE), updatedAt = now, empty = empty) else it }
        else
            idx + AgentSession(id, sanitizeAgentTitle(title, DEFAULT_TITLE), now, now, empty = empty)
        writeIndex(newIdx)
    }

    /** 当前标题是否已锁定（用于 ViewModel 决定是否自动改标题）。 */
    override fun isLocked(id: String): Boolean = synchronized(storeLock) { readIndex().firstOrNull { it.id == id }?.locked == true }

    /** 同一把锁里读-改-写一个会话：后台追加消息（推送记录）与前台写盘不互相覆盖。 */
    override fun update(id: String, title: String, lockTitle: Boolean, transform: (StoredConversation) -> StoredConversation): Unit =
        synchronized(storeLock) {
            save(id, transform(load(id) ?: StoredConversation()), title)
            if (lockTitle && !isLocked(id)) rename(id, title, lock = true)
        }

    // ── 内部 ──────────────────────────────────────────────────────────────

    private fun convoFile(id: String): File? {
        if (!isValidSessionId(id)) return null
        val baseDir = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        val target = runCatching { File(baseDir, "convo_$id.json").canonicalFile }.getOrNull() ?: return null
        val basePath = baseDir.toPath()
        val targetPath = target.toPath()
        if (targetPath == basePath || !targetPath.startsWith(basePath)) return null
        return target
    }

    private fun isWithinAllowedDirs(file: File, allowedDirs: List<File>): Boolean {
        val targetPath = runCatching { file.canonicalFile.toPath() }.getOrNull() ?: return false
        return allowedDirs.any { allowedDir ->
            val rootPath = runCatching { allowedDir.canonicalFile.toPath() }.getOrNull() ?: return@any false
            targetPath != rootPath && targetPath.startsWith(rootPath)
        }
    }

    private fun readIndex(): List<AgentSession> =
        indexFile.let { file ->
            val backend = indexBackend
            val raw = if (backend != null && backend.handles(file)) backend.read(file)
                else runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()
            raw?.let { runCatching { AppJson.decodeFromString<List<AgentSession>>(it) }.getOrNull() }.orEmpty()
        }

    /** 写不进去就抛（空间不足、权限），由调用方决定怎么提示；不再悄悄吞掉。 */
    private fun writeIndex(list: List<AgentSession>) {
        val file = indexFile
        val raw = AppJson.encodeToString(list)
        val backend = indexBackend
        if (backend != null && backend.handles(file)) backend.write(file, raw) else file.writeAtomically(raw)
    }

    private fun writeConvo(id: String, convo: StoredConversation) {
        val target = convoFile(id) ?: throw java.io.IOException("非法会话 id：$id")
        target.writeAtomically(AppJson.encodeToString(convo))
    }

    private fun StoredConversation.isEmpty() = messages.isEmpty() && llmHistory.trim().let { it.isEmpty() || it == "[]" }

    /** 先写临时文件再原子替换，写到一半被打断也不会留下半截 JSON；替换失败时原文件不动。 */
    private fun File.writeAtomically(text: String) {
        val tmp = File(parentFile, "$name.tmp")
        tmp.writeText(text)
        Files.move(tmp.toPath(), toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    interface IndexBackend {
        fun handles(file: File): Boolean
        fun read(file: File): String?
        fun write(file: File, value: String)
    }

    companion object {
        @Volatile var indexBackend: IndexBackend? = null

        const val DEFAULT_TITLE = AGENT_SESSION_DEFAULT_TITLE

        /** 合法会话 id 仅允许 ASCII 字母、数字、下划线与连字符（防路径穿越）。 */
        private val VALID_ID_REGEX = Regex("^[A-Za-z0-9_-]+$")

        /** 判断会话 id 是否合法。 */
        fun isValidSessionId(id: String): Boolean = VALID_ID_REGEX.matches(id)

        /** 进程内所有实例共用：后台 Worker 和屁岱页各自 new 一个 store，写的是同一批文件。 */
        private val storeLock = Any()
    }
}
