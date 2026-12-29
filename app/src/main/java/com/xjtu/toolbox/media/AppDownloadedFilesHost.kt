package com.xjtu.toolbox.media

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.provider.MediaStore
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import android.util.Log
import android.webkit.MimeTypeMap
import com.xjtu.toolbox.lms.LmsDownloadStore
import com.xjtu.toolbox.media.matchesUpload
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.app.l10n.AppStrings

private const val TAG = "AppDownloads"

/** 「文件类下载」那一半在 Android 侧的填法 —— `:feature:lms` 的 [DownloadedFilesHost] 实现。 */
class AppDownloadedFilesHost(context: Context) : DownloadedFilesHost {

    private val appContext = context.applicationContext

    // 只在下载页订阅。先注册再发送首个快照，避免错过首屏加载期间的文件变动。
    override fun fileChanges(taskChanges: Flow<Unit>): Flow<Unit> = callbackFlow {
        val resolver = appContext.contentResolver
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        val registered = try {
            resolver.registerContentObserver(MediaStore.Downloads.EXTERNAL_CONTENT_URI, true, observer)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
        // 无法观察目录时仍监听本地历史，并保留旧版跟随任务刷新的行为。
        val fallback = if (registered) null else launch { taskChanges.collect { trySend(Unit) } }
        val history = launch { LmsDownloadStore.changes.collect { trySend(Unit) } }
        awaitClose {
            history.cancel()
            fallback?.cancel()
            if (registered) resolver.unregisterContentObserver(observer)
        }
    }.conflate()

    private class LookupBatch {
        val lock = Mutex()
        var records: List<DownloadedFile>? = null
        var revision = -1L
    }

    private val pending = AtomicReference(LookupBatch())

    override suspend fun list(): List<DownloadedFile> = withContext(Dispatchers.IO) {
        var failed = false
        val files = LmsDownloadStore.listForDownloadManager(appContext) { failed = true }
        if (!failed) return@withContext files
        delay(500)
        LmsDownloadStore.listForDownloadManager(appContext)
    }

    /** 思源附件卡用它判「这份已经下过了」，判中了就打开而不是再下一份。 */
    override suspend fun findDownloaded(name: String, size: Long): DownloadedFile? {
        val batch = pending.get()
        // 同一轮组合中的附件先登记。开始读取前封批，后续打开、重试及下载后的查询都走新批次。
        yield()
        return withContext(Dispatchers.IO) {
            batch.lock.withLock {
                ensureActive()
                if (pending.get() === batch) pending.compareAndSet(batch, LookupBatch())
                val revision = LmsDownloadStore.changes.value
                val records = batch.records?.takeIf { batch.revision == revision } ?: run {
                    var failed = false
                    LmsDownloadStore.attachmentList(appContext) { failed = true }.also {
                        batch.records = if (failed) null else it
                        batch.revision = revision
                    }
                }
                records.firstOrNull { record ->
                    ensureActive()
                    record.matchesUpload(name, size) && fileStillThere(record.uri).also { available ->
                        // 文件缺失时历史会补位；权限错误也要允许下一次重新扫描。
                        if (!available) batch.records = null
                    }
                }
            }
        }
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
        AppStrings.current.mediaDownloadsPublicNote,
        AppStrings.current.mediaDownloadsVideoNote,
        AppStrings.current.mediaDownloadsDeleteRecordNote,
        AppStrings.current.mediaDownloadsCleanupNote,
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
        context.startActivity(Intent.createChooser(intent, AppStrings.current.mediaOpenFile).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        Log.w(TAG, "open $uri failed", it)
        com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.mediaFileMissing)
    }.isSuccess

/** 播放一个已下载完的回放文件。 */
fun openReplayFile(context: Context, task: DownloadTask) {
    try {
        val file = File(task.filePath)
        if (!file.exists()) {
            com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.mediaVideoMissing)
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
                    AppStrings.current.mediaChoosePlayer,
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
                        AppStrings.current.mediaOpenFile,
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                com.xjtu.toolbox.platform.showFailure(AppStrings.current.mediaCannotStartPlayer)
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Play video error", e)
        com.xjtu.toolbox.platform.showFailure(com.xjtu.toolbox.error.FriendlyError.of(e, AppStrings.current.mediaPlayVideo))
    }
}
