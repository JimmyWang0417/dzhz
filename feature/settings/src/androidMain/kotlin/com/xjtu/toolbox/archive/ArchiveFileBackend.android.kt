package com.xjtu.toolbox.archive

import com.xjtu.toolbox.platform.androidPlatformContext
import java.io.File

/** Android 侧的 `files` 层投影（只读）。 */
actual fun archiveFileBackend(): ArchiveFileBackend? {
    val context = androidPlatformContext() ?: return null
    return AndroidFileBackend(context.filesDir, context.cacheDir)
}

actual fun archiveCacheRoot(): String? = androidPlatformContext()?.cacheDir?.absolutePath

/** Android 文件投影：`files/agent_sessions/…` ⇄ `filesDir/…`、`files/schedule/…` ⇄ `cacheDir/data_cache<suffix>/`。 */
class AndroidFileBackend(
    private val dataRoot: File,
    private val cacheRoot: File?,
    private val indexReader: ((File) -> String?)? = null,
) : ArchiveFileBackend {

    override fun list(suffix: String, prefix: String): List<String> = when (prefix) {
        // 只导出 .json，原子写盘残留的 .tmp 不进备份
        "agent_sessions" -> agentSessionsDir(suffix)?.let { dir ->
            val names = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                .orEmpty().mapTo(mutableSetOf()) { "agent_sessions/${it.name}" }
            if (indexReader != null) {
                val index = resolveWithin(dir, "index.json")
                if (index != null && indexReader.invoke(index) != null) names.add("agent_sessions/index.json")
                else names.remove("agent_sessions/index.json")
            }
            names.sorted()
        }.orEmpty()
        // `files/schedule/<key>.json` 的键名升序；`.tmp` 残片要忽略。
        "schedule" -> scheduleDir(suffix)
            ?.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.map { "schedule/${it.name}" }
            ?.sorted()
            ?: emptyList()
        else -> emptyList()
    }

    override fun read(suffix: String, relPath: String): String? = when {
        relPath.startsWith("agent_sessions/") -> {
            val dir = agentSessionsDir(suffix) ?: return null
            val file = resolveWithin(dir, relPath.removePrefix("agent_sessions/")) ?: return null
            if (indexReader != null && relPath == "agent_sessions/index.json") return indexReader.invoke(file)
            if (file.isFile) runCatching { file.readText() }.getOrNull() else null
        }
        relPath.startsWith("schedule/") -> {
            val dir = scheduleDir(suffix) ?: return null
            val file = resolveWithin(dir, relPath.removePrefix("schedule/")) ?: return null
            if (file.isFile) runCatching { file.readText() }.getOrNull() else null
        }
        else -> null
    }

    /** mtime → `at`：成绩缓存那一族的年龄就是文件 mtime（[ArchiveScoreReport]）。 */
    override fun mtimeMs(suffix: String, relPath: String): Long? = when {
        relPath.startsWith("agent_sessions/") -> {
            val dir = agentSessionsDir(suffix) ?: return null
            val file = resolveWithin(dir, relPath.removePrefix("agent_sessions/")) ?: return null
            if (file.isFile) file.lastModified().takeIf { it > 0L } else null
        }
        relPath.startsWith("schedule/") -> {
            val dir = scheduleDir(suffix) ?: return null
            val file = resolveWithin(dir, relPath.removePrefix("schedule/")) ?: return null
            if (file.isFile) file.lastModified().takeIf { it > 0L } else null
        }
        else -> null
    }

    private fun agentSessionsDir(suffix: String): File? {
        if (!ArchivePaths.isSafeSuffix(suffix)) return null
        return resolveWithin(dataRoot, "agent_sessions$suffix")
    }

    private fun scheduleDir(suffix: String): File? {
        if (!ArchivePaths.isSafeSuffix(suffix)) return null
        return cacheRoot?.let { resolveWithin(it, "data_cache$suffix") }
    }

    private fun resolveWithin(root: File, relative: String): File? {
        if (!ArchivePaths.isSafeRelativePath(relative)) return null
        val rootCanonical = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val targetCanonical = runCatching { File(rootCanonical, relative).canonicalFile }.getOrNull() ?: return null
        val rootPath = rootCanonical.toPath()
        val targetPath = targetCanonical.toPath()
        if (targetPath == rootPath || !targetPath.startsWith(rootPath)) return null
        return targetCanonical
    }
}
