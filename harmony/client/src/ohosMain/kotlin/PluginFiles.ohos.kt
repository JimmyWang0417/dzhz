@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.plugin.PluginFiles
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.posix.*
import kotlin.uuid.Uuid

internal object PrivatePluginFiles : PluginFiles {
    private val directory get() = "${Host.directory}/plugins"
    private fun path(key: String): String {
        require(key.isNotBlank() && key != "." && key != ".." && key.none { it == '/' || it == '\\' || it == '\u0000' })
        check(mkdir(directory, 0x1c0u) == 0 || errno == EEXIST)
        return "$directory/$key"
    }

    override fun read(key: String, limit: Int): ByteArray? {
        val file = path(key)
        if (access(file, F_OK) != 0 && errno == ENOENT) return null
        return checkNotNull(readPrivateFile(file, limit)) { "无法读取插件文件" }
    }

    override fun replace(key: String, bytes: ByteArray) = replacePrivateFile(path(key), bytes)
    override fun remove(key: String) {
        check(unlink(path(key)) == 0 || errno == ENOENT)
    }

    override fun names(): List<String> {
        val dir = opendir(directory) ?: return emptyList()
        return try {
            buildList {
                while (true) {
                    val entry = readdir(dir) ?: break
                    add(entry.pointed.d_name.toKString())
                }
            }
        } finally { closedir(dir) }
    }
}

// Startup cleanup and the picker can operate on different dispatchers.
private val importsLock = Any()
private val liveImports = mutableSetOf<String>()
private val temporaryImport = Regex("import-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}[.]part")

internal fun activeImportNames(): Set<String> = synchronizedBlock(importsLock) { liveImports.toSet() }
internal fun importStageName(name: String) = temporaryImport.matches(name)

internal fun clearAbandonedImports(): Int {
    val dir = opendir(Host.directory) ?: return 0
    var count = 0
    try {
        while (true) {
            val name = readdir(dir)?.pointed?.d_name?.toKString() ?: break
            if (!importStageName(name)) continue
            synchronizedBlock(importsLock) {
                if (name !in liveImports && unlink("${Host.directory}/$name") == 0) count++
            }
        }
    } finally { closedir(dir) }
    return count
}

internal suspend fun pickArchiveBytes(limit: Int): ByteArray? {
    val token = Uuid.random().toString()
    val name = "import-$token.part"
    val path = "${Host.directory}/$name"
    synchronizedBlock(importsLock) { check(liveImports.add(name)) }
    return try {
        if (Host.call("pickArchive", token, limit.toString()).isEmpty()) null
        else withContext(Dispatchers.Default) { checkNotNull(readPrivateFile(path, limit)) }
    } finally {
        synchronizedBlock(importsLock) {
            unlink(path)
            liveImports.remove(name)
        }
    }
}
