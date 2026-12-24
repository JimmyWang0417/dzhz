@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.archive

import com.xjtu.toolbox.platform.keyValueStoreRootPath
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile

/** iOS 侧的 `files` 层投影（只读），目录布局与桌面一致（数据根 = [keyValueStoreRootPath]）。 */
actual fun archiveFileBackend(): ArchiveFileBackend? = IosFileBackend(keyValueStoreRootPath())

/** iOS 没有 `cacheDir` 这一层，与桌面一样恒 null。 */
actual fun archiveCacheRoot(): String? = null

/**
 * `files/agent_sessions/…` ⇄ `<根>/agent_sessions<suffix>/…`；
 * `files/schedule/<key>.json` ⇄ `<根>/schedule_cache<suffix>.json` 里的键 `<key>`，
 * 年龄取侧挂键 `<key>#written_at`（同桌面 `JvmFileBackend`）。
 *
 * 路径只做 [ArchivePaths] 的字面校验，不解析符号链接（沙盒内无外部链接；TODO 需要时补 realpath 校验）。
 */
private class IosFileBackend(private val root: String) : ArchiveFileBackend {

    override fun list(suffix: String, prefix: String): List<String> = when (prefix) {
        AGENT_SESSIONS_DIR -> {
            if (!ArchivePaths.isSafeSuffix(suffix)) emptyList()
            else (NSFileManager.defaultManager.contentsOfDirectoryAtPath("$root/$AGENT_SESSIONS_DIR$suffix", null)
                ?: emptyList<Any?>())
                .filterIsInstance<String>()
                .filter { it.endsWith(".json") }
                .map { "$AGENT_SESSIONS_DIR/$it" }
                .sorted()
        }
        SCHEDULE_DIR -> schedule(suffix)?.keys
            ?.filterNot { it.endsWith(ArchiveCodec.WRITTEN_AT_SUFFIX) }
            ?.filter { "/" !in it }
            ?.map { "$SCHEDULE_DIR/$it.json" }
            ?.sorted()
            ?: emptyList()
        else -> emptyList()
    }

    override fun read(suffix: String, relPath: String): String? = when {
        relPath.startsWith("$AGENT_SESSIONS_DIR/") -> {
            val rel = relPath.removePrefix("$AGENT_SESSIONS_DIR/")
            if (!ArchivePaths.isSafeSuffix(suffix) || !ArchivePaths.isSafeRelativePath(rel)) null
            else readText("$root/$AGENT_SESSIONS_DIR$suffix/$rel")
        }
        relPath.startsWith("$SCHEDULE_DIR/") -> scheduleKeyOf(relPath)?.let { schedule(suffix)?.get(it) }
        else -> null
    }

    override fun mtimeMs(suffix: String, relPath: String): Long? {
        if (!relPath.startsWith("$SCHEDULE_DIR/")) return null
        val key = scheduleKeyOf(relPath) ?: return null
        return schedule(suffix)?.get(key + ArchiveCodec.WRITTEN_AT_SUFFIX)?.toLongOrNull()
    }

    private fun scheduleKeyOf(relPath: String): String? =
        relPath.removePrefix("$SCHEDULE_DIR/")
            .takeIf { it != relPath && it.endsWith(".json") }
            ?.removeSuffix(".json")
            ?.takeIf { ArchivePaths.isSafeSegment(it) }

    private fun schedule(suffix: String): Map<String, String>? {
        if (!ArchivePaths.isSafeSuffix(suffix)) return null
        val text = readText("$root/$SCHEDULE_STORE_PREFIX$suffix.json") ?: return null
        return runCatching { Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content } }.getOrNull()
    }

    private fun readText(path: String): String? = NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)

    private companion object {
        const val AGENT_SESSIONS_DIR = "agent_sessions"
        const val SCHEDULE_DIR = "schedule"

        /** 与桌面 `DesktopScheduleHost.SCHEDULE_CACHE_STORE` 同名；iOS 壳的课表缓存店也要用这个名字。 */
        const val SCHEDULE_STORE_PREFIX = "schedule_cache"
    }
}
