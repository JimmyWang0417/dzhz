package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsReplayTransfer
import com.xjtu.toolbox.lms.LmsReplayVideo
import com.xjtu.toolbox.lms.lmsReplayTaskKey
import com.xjtu.toolbox.lms.resolveReplayDownload
import com.xjtu.toolbox.media.DownloadDirInfo
import com.xjtu.toolbox.media.DownloadEngine
import com.xjtu.toolbox.media.DownloadFileSystem
import com.xjtu.toolbox.media.DownloadItem
import com.xjtu.toolbox.media.DownloadManager
import com.xjtu.toolbox.media.DownloadRequest
import com.xjtu.toolbox.media.DownloadTask
import com.xjtu.toolbox.media.JsonDownloadTaskStore
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.media.toDownloadItem
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.lms.lmsReplayTaskActivity
import kotlinx.coroutines.job
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

internal const val LOCAL_REPLAY_PREFIX = "dzhz-replay:"

internal fun harmonyDownloadDirInfo(hasReplayDirectory: Boolean) = DownloadDirInfo(
    filesLocation = "在系统文件选择器中指定的位置",
    notes = if (hasReplayDirectory) listOf(
        "课堂回放保存在应用私有目录，卸载应用会一并清除",
    ) else emptyList(),
)

internal class HarmonyReplayDownloads(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val accountId: String,
    private val scope: CoroutineScope,
    private val freshDetail: suspend (Int) -> LmsActivity,
) : com.xjtu.toolbox.lms.KtorLmsReplayDelegate {
    override val changes get() = manager.changes
    private val partition = replayPartition(accountId)
    private val fileSystem = ReplayFileSystem(replayRoot(partition), ::current)
    private val transfer = LmsReplayTransfer(
        campusPublicClient,
        resolve = { resolveReplayDownload(it, freshDetail) },
        ownsPath = { current() && fileSystem.containsVideo(it) },
    )

    private val engine = object : DownloadEngine by transfer {
        override suspend fun download(request: DownloadRequest, onProgress: suspend (Long, Long) -> Unit) =
            forCurrentAccount {
                transfer.download(request) { bytes, total ->
                    requireCurrent()
                    reportBackgroundTransfer(bytes, total)
                    onProgress(bytes, total)
                }
            }
    }
    val manager by lazy {
        val store = ReplayTaskStore(
            db = ReplayRdb(partition, scope.coroutineContext.job),
            legacy = {
                val file = base64UrlEncode("lms_replays_$partition".encodeToByteArray())
                FileStore("${Host.directory}/$file", requireReadable = true).getString(JsonDownloadTaskStore.KEY_ROWS)
            },
            owns = { fileSystem.containsVideo(it.filePath) && lmsReplayTaskActivity(it.videoUrl) == it.activityId },
            current = ::current,
            commitGuard = { commit -> accounts.withIdentityLock(commit) },
        )
        DownloadManager(
            store, engine, fileSystem,
            CoroutineScope(scope.coroutineContext + Dispatchers.IO),
            runWorker = { work ->
                withBackgroundTransfer(
                    enqueueIfCurrent = { enqueue ->
                        accounts.withIdentityLock { if (current()) enqueue() }
                    },
                    block = work,
                )
            },
        )
    }

    private fun current() = scope.isActive && accounts.ownsSession(epoch, accountId)

    private suspend fun <T> forCurrentAccount(block: suspend () -> T): T {
        requireCurrent()
        return try {
            accounts.withAccount(epoch) { owner -> owner.inSession(block) }.also { requireCurrent() }
        } catch (_: AccountSwitchedException) {
            throw CancellationException("账号已切换")
        }
    }

    private suspend fun requireCurrent() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw CancellationException("账号已切换")
    }

    override suspend fun enqueue(courseName: String, title: String, activity: Int, videos: List<LmsReplayVideo>): Int =
        forCurrentAccount {
            val items = videos.mapNotNull { it.toDownloadItem(lmsReplayTaskKey(activity, it)) }.distinctBy(DownloadItem::url)
            manager.enqueueDownloads(courseName, title, activity, items).size
        }

    override suspend fun states(activity: Int): Map<String, String> = forCurrentAccount {
        manager.replayDownloadStates(activity)
    }

    /** 共享管理器已核对记录与长度。平台只接受当前账号的私有回放路径。 */
    fun playback(task: DownloadTask): VideoPlayRequest? {
        if (!canPlayLocal(task.filePath)) return null
        return VideoPlayRequest(
            title = task.activityTitle,
            instructorUrl = LOCAL_REPLAY_PREFIX + task.filePath,
            encoderUrl = null,
            isLive = false,
            instructorMimeType = "video/mp4",
        )
    }

    fun canPlayLocal(path: String) = current() && fileSystem.containsVideo(path)
}

private fun replayPartition(accountId: String) = casSha256(accountId.encodeToByteArray()).toHexString()
private fun replayRoot(partition: String) = "${Host.directory}/replays_$partition"
private fun replayStore(partition: String) = keyValueStore("lms_replays_$partition")

internal suspend fun clearReplayDownloads(accountId: String) = withContext(Dispatchers.IO) {
    val partition = replayPartition(accountId)
    val cleanup = com.xjtu.toolbox.account.AccountCleanup()
    cleanup.step { replayStore(partition).erasePartition() }
    cleanup.step {
        val database = ReplayRdb(partition)
        try {
            database.begin()
            try {
                database.execute("DROP TABLE IF EXISTS tasks")
                database.execute("DROP TABLE IF EXISTS replay_meta")
                database.commit()
            } catch (failure: Throwable) {
                database.rollback()
                throw failure
            }
        } finally { database.close() }
    }
    cleanup.step {
        val root = Path(replayRoot(partition))
        val fs = SystemFileSystem
        if (fs.exists(root)) {
            for (entry in fs.list(root)) {
                if (fs.metadataOrNull(entry)?.isDirectory == true) {
                    fs.list(entry).filter { replayFileName(it.name) }.forEach { fs.delete(it, mustExist = false) }
                    if (fs.list(entry).isEmpty()) fs.delete(entry, mustExist = false)
                } else if (replayFileName(entry.name)) {
                    fs.delete(entry, mustExist = false)
                }
            }
            if (fs.list(root).isEmpty()) fs.delete(root, mustExist = false)
        }
    }
    cleanup.finish()
}

private fun replayFileName(name: String) = name.removeSuffix(".part.tag").removeSuffix(".part").endsWith(".mp4")

private class ReplayFileSystem(
    override val downloadRoot: String,
    private val current: () -> Boolean,
) : DownloadFileSystem {
    override fun ownsPrivateDownload(path: String) = current() && containsVideo(path)

    fun containsVideo(path: String): Boolean {
        if (!path.startsWith("$downloadRoot/") || !path.endsWith(".mp4")) return false
        val parts = path.removePrefix("$downloadRoot/").split('/')
        return parts.size in 1..2 && parts.all(::validSegment)
    }

    override suspend fun ensureDirectory(path: String): Boolean = withContext(Dispatchers.IO) {
        require(current())
        require(path == downloadRoot || (
            path.startsWith("$downloadRoot/") && validSegment(path.removePrefix("$downloadRoot/"))
        ))
        SystemFileSystem.createDirectories(Path(path))
        true
    }

    override suspend fun fileSize(path: String): Long = withContext(Dispatchers.IO) {
        if (!current()) throw CancellationException("账号已切换")
        if (!containsVideo(path.removeSuffix(".part.tag").removeSuffix(".part"))) return@withContext 0
        SystemFileSystem.metadataOrNull(Path(path))?.takeIf { it.isRegularFile }?.size ?: 0
    }

    override suspend fun deleteFile(path: String): Boolean = withContext(Dispatchers.IO) {
        if (!current() || !containsVideo(path)) return@withContext false
        SystemFileSystem.delete(Path(path), mustExist = false)
        true
    }

    private fun validSegment(part: String) = part.isNotEmpty() && part != "." && part != ".." &&
        part.none { it == '/' || it == '\\' || it.isISOControl() }
}
