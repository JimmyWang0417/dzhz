package com.xjtu.toolbox.media

import android.content.Context
import android.content.Intent
import android.util.Log
import android.webkit.MimeTypeMap
import com.xjtu.toolbox.lms.LmsDownloadStore
import com.xjtu.toolbox.media.matchesUpload
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "AppDownloads"

/** 「文件类下载」那一半在 Android 侧的填法 —— `:feature:lms` 的 [DownloadedFilesHost] 实现。 */
class AppDownloadedFilesHost(context: Context) : DownloadedFilesHost {

    private val appContext = context.applicationContext

    override suspend fun list(): List<DownloadedFile> = withContext(Dispatchers.IO) {
        LmsDownloadStore.listForDownloadManager(appContext)
    }

    /** 思源附件卡用它判「这份已经下过了」，判中了就打开而不是再下一份。 */
    override suspend fun findDownloaded(name: String, size: Long): DownloadedFile? =
        withContext(Dispatchers.IO) {
            // 记录还在不代表文件还在：用户可能在系统文件管理器里删了。打不开就不算下过，
            // 附件卡才会重新给「下载」；确认文件没了的顺手把记录也清掉（#1008）
            LmsDownloadStore.getAll(appContext)
                .filter { it.matchesUpload(name, size) }
                .firstOrNull { record -> fileStillThere(record.uri) }
        }

    private fun fileStillThere(ref: String): Boolean = try {
        appContext.contentResolver.openFileDescriptor(android.net.Uri.parse(ref), "r")?.use { true } ?: false
    } catch (e: java.io.FileNotFoundException) {
        LmsDownloadStore.remove(appContext, ref, fileDeleted = true)
        false
    } catch (e: Exception) {
        // 权限之类的原因打不开：文件可能还在，记录留着，只是这次不当成已下载
        Log.w(TAG, "check downloaded file failed: $ref", e)
        false
    }

    override fun open(record: DownloadedFile) {
        openDownloadedFile(appContext, android.net.Uri.parse(record.uri), record.mimeType)
    }

    fun openUri(ref: String): Boolean {
        val uri = android.net.Uri.parse(ref)
        val mimeType = runCatching { appContext.contentResolver.getType(uri) }.getOrNull() ?: return false
        return openDownloadedFile(appContext, uri, mimeType)
    }

    override suspend fun delete(record: DownloadedFile) {
        withContext(Dispatchers.IO) {
            val deleted = appContext.contentResolver.delete(android.net.Uri.parse(record.uri), null, null) > 0
            LmsDownloadStore.remove(appContext, record.uri, fileDeleted = deleted)
        }
    }
}

/** 下载目录信息弹窗里的位置与说明（Android）。 */
fun appDownloadDirInfo(): DownloadDirInfo = DownloadDirInfo(
    filesLocation = LmsDownloadStore.publicDisplayPath(),
    notes = listOf(
        "成绩单、思源课件、资料站文件统一保存到公共下载目录，系统文件管理器可见，卸载 App 不会丢",
        "课堂回放视频保存在应用专属目录（无需存储权限），支持外部播放器播放；卸载 App 会一并清除",
        "删除记录仅删除数据库记录，不删除视频文件",
        "清理模式下可勾选\"同时删除文件\"彻底删除",
    ),
)

/** 打开一个文件类下载。[context] 是 Application，启动选择器必须带 NEW_TASK，否则直接抛异常。 */
private fun openDownloadedFile(context: Context, uri: android.net.Uri, mimeType: String?): Boolean =
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                uri,
                mimeType.orEmpty().ifBlank { "*/*" },
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "打开文件").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        Log.w(TAG, "open $uri failed", it)
        com.xjtu.toolbox.platform.showBriefMessage("文件已被移动或删除")
    }.isSuccess

/** 播放一个已下载完的回放文件。 */
fun openReplayFile(context: Context, task: DownloadTask) {
    try {
        val file = File(task.filePath)
        if (!file.exists()) {
            com.xjtu.toolbox.platform.showBriefMessage("视频文件不存在")
            return
        }
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(file.extension.lowercase())
            ?: "*/*"
        try {
            val uri = android.net.Uri.fromFile(file)
            context.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mime)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    "选择播放器",
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            try {
                val contentUri = androidx.core.content.FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(contentUri, mime)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        },
                        "打开文件",
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                com.xjtu.toolbox.platform.showBriefMessage("无法启动播放器，请使用系统文件管理器查看")
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Play video error", e)
        com.xjtu.toolbox.platform.showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(e, "播放视频"))
    }
}
