package com.xjtu.toolbox.media

import android.content.Context
import android.os.Environment
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 下载落盘能力在 Android 侧的填法 —— `:shared:model` 的 [DownloadFileSystem] 实现。 */
class AppDownloadFileSystem(context: Context) : DownloadFileSystem {

    private val appContext = context.applicationContext

    // 应用专属外部目录：Android 10+ 分区存储下没有权限写公共 Downloads（mkdirs 会静默失败）。
    private val downloadDir: File by lazy {
        val base = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(appContext.filesDir, "Download")
        // 目录名沿用 class 课程回放时代的 ClassReplay：改名会让用户已下载的文件「消失」，
        // file_provider_paths.xml 里的路径也要跟着对上。
        File(base, "ClassReplay").also { it.mkdirs() }
    }

    override val downloadRoot: String get() = downloadDir.absolutePath

    override fun ownsPrivateDownload(path: String): Boolean = ownsReplayDownload(downloadDir, path)

    override suspend fun ensureDirectory(path: String): Boolean = withContext(Dispatchers.IO) {
        val dir = File(path)
        dir.mkdirs() || dir.isDirectory
    }

    override suspend fun fileSize(path: String): Long = withContext(Dispatchers.IO) {
        val file = File(path)
        if (file.exists()) file.length() else 0L
    }

    override suspend fun deleteFile(path: String): Boolean = withContext(Dispatchers.IO) {
        val file = File(path)
        !file.exists() || file.delete()
    }
}
