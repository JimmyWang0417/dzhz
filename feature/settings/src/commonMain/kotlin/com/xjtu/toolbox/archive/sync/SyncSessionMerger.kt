package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.agent.AgentSession
import com.xjtu.toolbox.agent.StoredConversation
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.util.AppJson

/** `agent_sessions` 按 `convo_<id>.json` 三方合并并重建 `index.json`。 */
internal object SyncSessionMerger {
    private const val SESSIONS_PREFIX = "agent_sessions/"
    private const val INDEX_REL = "agent_sessions/index.json"
    private const val CONVO_PREFIX = "agent_sessions/convo_"

    fun isSessionFile(relPath: String): Boolean = relPath.startsWith(SESSIONS_PREFIX)

    fun isSessionConvo(relPath: String): Boolean = sessionIdOf(relPath) != null

    /** 合并只管索引和对话正文，目录里别的文件不认。 */
    fun isMergeable(relPath: String): Boolean = relPath == INDEX_REL || isSessionConvo(relPath)

    fun sessionIdOf(relPath: String): String? {
        if (!relPath.startsWith(CONVO_PREFIX) || !relPath.endsWith(".json")) return null
        val id = relPath.removePrefix(CONVO_PREFIX).removeSuffix(".json")
        return id.takeIf { it.isNotEmpty() && '/' !in it && '\\' !in it && it != "." && it != ".." }
    }

    data class Output(
        val mergedFiles: List<ArchiveFile>,
        val localMutations: List<FileMutation>,
        val fileHashes: Map<String, String>,
        val remoteChanged: Boolean,
    )

    fun mergeSessions(
        baseFiles: Map<String, String>,
        localFiles: List<ArchiveFile>,
        remoteFiles: List<ArchiveFile>,
        syncSessions: Boolean,
    ): Output {
        if (!syncSessions) {
            return Output(
                mergedFiles = remoteFiles.filter { isSessionFile(it.relPath) },
                localMutations = emptyList(),
                fileHashes = baseFiles.filterKeys(::isSessionFileKey),
                remoteChanged = false,
            )
        }
        val localByKey = localFiles.filter { isSessionFile(it.relPath) }
            .associateBy { SyncValueCodec.fileKey(it.suffix, it.relPath) }
        val remoteByKey = remoteFiles.filter { isSessionFile(it.relPath) }
            .associateBy { SyncValueCodec.fileKey(it.suffix, it.relPath) }
        val suffixes = (localByKey.values + remoteByKey.values).map { it.suffix }.distinct().sorted()
        val merged = mutableListOf<ArchiveFile>()
        val mutations = mutableListOf<FileMutation>()
        val hashes = linkedMapOf<String, String>()
        var remoteChanged = false

        for (suffix in suffixes) {
            val idxKey = SyncValueCodec.fileKey(suffix, INDEX_REL)
            val lIdxRaw = localByKey[idxKey]?.content
            val rIdxRaw = remoteByKey[idxKey]?.content
            val lIdx = parseIndex(lIdxRaw)
            val rIdx = parseIndex(rIdxRaw)
            val paths = (
                localByKey.values.filter { it.suffix == suffix && isSessionConvo(it.relPath) }.map { it.relPath } +
                    remoteByKey.values.filter { it.suffix == suffix && isSessionConvo(it.relPath) }.map { it.relPath }
                ).distinct().sorted()

            val surviving = linkedSetOf<String>()
            val winningConvos = linkedMapOf<String, String>()
            for (relPath in paths) {
                val id = sessionIdOf(relPath) ?: continue
                val key = SyncValueCodec.fileKey(suffix, relPath)
                val lText = localByKey[key]?.content
                val rText = remoteByKey[key]?.content
                val winner = pickTextWinner(
                    baseFiles[key],
                    lText, lText?.let(SyncValueCodec::hashString), lIdx[id]?.updatedAt,
                    rText, rText?.let(SyncValueCodec::hashString), rIdx[id]?.updatedAt,
                )
                if (winner == null) {
                    if (lText != null) mutations += FileMutation(suffix, relPath, null)
                    if (rText != null) remoteChanged = true
                } else {
                    surviving += id
                    winningConvos[id] = winner
                    merged += ArchiveFile(suffix, relPath, winner)
                    hashes[key] = SyncValueCodec.hashString(winner)
                    if (lText != winner) mutations += FileMutation(suffix, relPath, winner)
                    if (rText != winner) remoteChanged = true
                }
            }
            if (surviving.isNotEmpty() || lIdx.isNotEmpty() || rIdx.isNotEmpty() || lIdxRaw != null || rIdxRaw != null) {
                val rebuilt = rebuildIndexJson(surviving, lIdx, rIdx, winningConvos)
                merged += ArchiveFile(suffix, INDEX_REL, rebuilt)
                hashes[idxKey] = SyncValueCodec.hashString(rebuilt)
                if (lIdxRaw != rebuilt) {
                    mutations += FileMutation(suffix, INDEX_REL, rebuilt)
                }
                if (rIdxRaw != rebuilt) remoteChanged = true
            }
        }
        return Output(merged, mutations, hashes, remoteChanged)
    }

    fun pickTextWinner(
        baseHash: String?,
        localContent: String?,
        localHash: String?,
        localAt: Long?,
        remoteContent: String?,
        remoteHash: String?,
        remoteAt: Long?,
    ): String? = when {
        localContent == null && remoteContent == null -> null
        localContent == null -> if (baseHash != null && baseHash == remoteHash) null else remoteContent
        remoteContent == null -> if (baseHash != null && baseHash == localHash) null else localContent
        localHash == remoteHash -> localContent
        baseHash != null && localHash == baseHash -> remoteContent
        baseHash != null && remoteHash == baseHash -> localContent
        remoteAt != null && localAt != null && remoteAt > localAt -> remoteContent
        else -> localContent
    }

    private fun parseIndex(raw: String?): Map<String, AgentSession> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { AppJson.decodeFromString<List<AgentSession>>(raw) }
            .getOrDefault(emptyList())
            .filter { it.id.isNotBlank() }
            .associateBy { it.id }
    }

    private fun rebuildIndexJson(
        ids: Set<String>,
        localIdx: Map<String, AgentSession>,
        remoteIdx: Map<String, AgentSession>,
        winningConvos: Map<String, String>,
    ): String {
        val entries = ids.map { id ->
            val l = localIdx[id]
            val r = remoteIdx[id]
            val baseMeta = when {
                l == null && r != null -> r
                r == null && l != null -> l
                l != null && r != null -> if (r.updatedAt > l.updatedAt) r else l
                else -> AgentSession(id = id, title = SettingsStrings.current.syncNewChatTitle)
            }
            baseMeta.copy(empty = deriveEmpty(winningConvos[id], baseMeta.empty))
        }.sortedWith(compareByDescending<AgentSession> { it.updatedAt }.thenBy { it.id })
        return AppJson.encodeToString(entries)
    }

    private fun deriveEmpty(winningConvoJson: String?, fallback: Boolean): Boolean {
        if (winningConvoJson == null) return fallback
        val convo = runCatching { AppJson.decodeFromString<StoredConversation>(winningConvoJson) }.getOrNull()
            ?: return fallback
        return convo.messages.isEmpty() && convo.llmHistory.trim().let { it.isEmpty() || it == "[]" }
    }

    private fun isSessionFileKey(key: String): Boolean {
        val slash = key.indexOf('/')
        return slash >= 0 && key.substring(slash + 1).startsWith(SESSIONS_PREFIX)
    }
}
