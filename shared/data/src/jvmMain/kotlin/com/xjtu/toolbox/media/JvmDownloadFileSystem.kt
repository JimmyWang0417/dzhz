package com.xjtu.toolbox.media

import com.xjtu.toolbox.platform.dataRootOverride
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 下载落盘能力在 JVM（桌面）侧的填法 —— `:shared:model` 的 [DownloadFileSystem] 实现。 */
class JvmDownloadFileSystem(
    private val root: File = defaultDownloadRoot(),
) : DownloadFileSystem {

    override val downloadRoot: String get() = root.absolutePath

    override fun ownsPrivateDownload(path: String): Boolean = ownsReplayDownload(root, path)

    override suspend fun ensureDirectory(path: String): Boolean = withContext(Dispatchers.IO) {
        val dir = File(path)
        runCatching { Files.createDirectories(dir.toPath()) }
        dir.isDirectory
    }

    override suspend fun fileSize(path: String): Long = withContext(Dispatchers.IO) {
        val file = File(path).toPath()
        if (Files.isRegularFile(file)) runCatching { Files.size(file) }.getOrDefault(0L) else 0L
    }

    override suspend fun deleteFile(path: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            Files.deleteIfExists(File(path).toPath())
            true
        }.getOrDefault(false)
    }
}

/** 桌面端的下载根目录。 */
internal fun defaultDownloadRoot(): File {
    val override = dataRootOverride
    if (override != null) return File(File(override, "Downloads"), "ClassReplay")
    return File(File(System.getProperty("user.home") ?: ".", "Downloads"), "ClassReplay")
}
