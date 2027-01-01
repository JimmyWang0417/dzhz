package com.xjtu.toolbox.ios

import androidx.compose.runtime.Stable
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.campus.IosLmsStorage
import com.xjtu.toolbox.campus.IosSavedFile
import com.xjtu.toolbox.campus.iosReplayTaskKey
import com.xjtu.toolbox.campus.lms
import com.xjtu.toolbox.campus.replayDownloads
import com.xjtu.toolbox.lms.LmsDownloadJob
import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.lms.LmsReplayVideo
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.media.DownloadDirInfo
import com.xjtu.toolbox.media.DownloadEngine
import com.xjtu.toolbox.media.DownloadFileSystem
import com.xjtu.toolbox.media.DownloadItem
import com.xjtu.toolbox.media.DownloadManager
import com.xjtu.toolbox.media.DownloadOutcome
import com.xjtu.toolbox.media.DownloadRequest
import com.xjtu.toolbox.media.DownloadStatus
import com.xjtu.toolbox.media.DownloadTask
import com.xjtu.toolbox.media.DownloadsHost
import com.xjtu.toolbox.media.JsonDownloadTaskStore
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.platform.KeyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState
import com.xjtu.toolbox.ios.l10n.IosStrings

private const val REPLAY_FOLDER = "课堂回放" // l10n-ignore
private const val REPLAY_TASKS_STORE = "lms_replays"

private fun replayTaskStore(accountId: String): KeyValueStore = IosPathStore(iosAccountStore(REPLAY_TASKS_STORE, accountId))

internal fun clearIosReplayTasks(accountId: String) = replayTaskStore(accountId).erasePartition()

internal val iosDownloadDirInfo = DownloadDirInfo(
    filesLocation = IosStrings.current.replaysFilesLocation,
    notes = listOf(
        IosStrings.current.replaysTipPerAccount,
        IosStrings.current.replaysTipDelete,
        IosStrings.current.replaysTipUninstall,
    ),
)

/** 当前账号的学习资料：下载的文件、回放队列、学堂取数。跨页面共用，所以跟着 workspace 只建一份。 */
@Stable
internal class IosStudy(val workspace: IosWorkspace) {
    val files = IosFiles(workspace)

    /** 演示账号没有。 */
    val replays: IosReplays? = workspace.session?.let { IosReplays(workspace, it) }

    val lms: LmsSource? by lazy {
        replays?.let { queue -> workspace.session?.lms(IosLmsFiles(files, queue)) }
    }
}

private var currentStudy: IosStudy? = null

/** 只在主线程取。换账号后 workspace 是新的一份，这里也跟着换。 */
internal val IosWorkspace.study: IosStudy
    get() = currentStudy?.takeIf { it.workspace === this } ?: IosStudy(this).also { currentStudy = it }

private class IosLmsFiles(private val files: IosFiles, private val replays: IosReplays) : IosLmsStorage {
    override val pathLabel get() = IosStrings.current.replaysPathLabel

    override suspend fun save(
        job: LmsDownloadJob,
        fetch: suspend (write: (ByteArray) -> Unit) -> IosSavedFile,
    ): LmsDownloadResult = files.saveLms(job, fetch)

    override val replayChanges: Flow<Unit> get() = replays.host.changes

    override suspend fun queueReplays(
        courseName: String,
        activityTitle: String,
        activityId: Int,
        videos: List<LmsReplayVideo>,
    ): Int = replays.enqueue(courseName, activityTitle, activityId, videos)

    override suspend fun replayStates(activityId: Int): Map<String, String> = replays.states(activityId)
}

/** 课堂回放的下载队列。任务表落盘，没下完的留着半截文件，下次接着下。 */
@Stable
internal class IosReplays(private val workspace: IosWorkspace, session: IosCampusSession) {
    private val fileSystem = IosReplayFiles(workspace)
    private val transfer = session.replayDownloads(fileSystem::ownsVideo)

    private val manager = DownloadManager(
        store = JsonDownloadTaskStore(replayTaskStore(workspace.accountId)),
        engine = IosReplayEngine(transfer),
        fileSystem = fileSystem,
        // 换账号时跟着 workspace 一起停；单个任务出错不牵连别的
        scope = workspace.scope + SupervisorJob(workspace.scope.coroutineContext[Job]) + Dispatchers.IO,
    )

    /** 下载管理页用的。沙盒路径用户看不懂也找不到，换成「文件」App 里的位置。 */
    val host: DownloadsHost = object : DownloadsHost by manager {
        override val videoDirPath get() = IosStrings.current.replaysVideoDirPath(REPLAY_FOLDER)
    }

    suspend fun enqueue(courseName: String, title: String, activityId: Int, videos: List<LmsReplayVideo>): Int {
        val items = videos.mapNotNull { video ->
            iosReplayTaskKey(activityId, video)?.let { key ->
                DownloadItem(cameraType = if (video.label.contains("instructor", ignoreCase = true)) "instructor" else "encoder", url = key)
            }
        }.distinctBy { it.url }
        // 文件名由标题拼成，太长会超过系统上限
        return manager.enqueueDownloads(fitIosBytes(courseName, 200), fitIosBytes(title, 180), activityId, items).size
    }

    suspend fun states(activityId: Int): Map<String, String> =
        manager.getAllTasks().filter { it.activityId == activityId }.sortedBy { it.createTime }.associate { it.videoUrl to it.status }

    /** 下完的回放直接在 App 里播；没下完或不是自己的返回 null。 */
    fun playback(task: DownloadTask): VideoPlayRequest? {
        if (task.status != DownloadStatus.COMPLETED || !canPlay(task.filePath)) return null
        return VideoPlayRequest(
            title = task.activityTitle,
            instructorUrl = IOS_LOCAL_VIDEO + task.filePath,
            encoderUrl = null,
            isLive = false,
            instructorMimeType = "video/mp4",
        )
    }

    fun canPlay(path: String): Boolean = fileSystem.ownsVideo(path) && SystemFileSystem.exists(Path(path))
}

/**
 * 退到后台后系统只再给几十秒，到点 App 被挂起，连接随之断开。
 * 这种断开不算失败：回到前台再接着下，用户不用手动点继续。
 */
private class IosReplayEngine(private val transfer: DownloadEngine) : DownloadEngine by transfer {
    override suspend fun download(
        request: DownloadRequest,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): DownloadOutcome {
        while (true) {
            val outcome = withIosBackgroundTime(IosStrings.current.replaysBgDownload) { time ->
                try {
                    transfer.download(request, onProgress)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    if (!time.expired) throw failure
                    null
                }
            }
            if (outcome != null) return outcome
            awaitForeground()
        }
    }

    private suspend fun awaitForeground() = withContext(Dispatchers.Main) {
        while (UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateActive) delay(1_000)
    }
}

/** 回放放在账号目录的「课堂回放/课程名/」下，只认这里面的 mp4。 */
private class IosReplayFiles(private val workspace: IosWorkspace) : DownloadFileSystem {
    private val accountRoot = iosDownloadsRoot(workspace.accountId)
    override val downloadRoot = "$accountRoot/$REPLAY_FOLDER"

    override fun ownsPrivateDownload(path: String): Boolean = ownsVideo(path)

    fun ownsVideo(path: String): Boolean {
        if (!workspace.isCurrent() || !path.startsWith("$downloadRoot/") || !path.endsWith(".mp4")) return false
        val parts = path.removePrefix("$downloadRoot/").split('/')
        return parts.size in 1..2 && parts.all(::validSegment)
    }

    override suspend fun ensureDirectory(path: String): Boolean = withContext(Dispatchers.IO) {
        require(path == downloadRoot || path.startsWith("$downloadRoot/") && validSegment(path.removePrefix("$downloadRoot/")))
        ensureIosDownloadsRoot(accountRoot)
        SystemFileSystem.createDirectories(Path(path))
        true
    }

    override suspend fun fileSize(path: String): Long = withContext(Dispatchers.IO) {
        if (!workspace.isCurrent()) throw CancellationException(IosStrings.current.commonAccountSwitched)
        if (!ownsVideo(path)) return@withContext 0L
        SystemFileSystem.metadataOrNull(Path(path))?.takeIf { it.isRegularFile }?.size ?: 0L
    }

    override suspend fun deleteFile(path: String): Boolean = withContext(Dispatchers.IO) {
        if (!ownsVideo(path)) return@withContext false
        SystemFileSystem.delete(Path(path), mustExist = false)
        true
    }

    private fun validSegment(part: String) =
        part.isNotEmpty() && part != "." && part != ".." && part.none { it == '/' || it == '\\' || it.isISOControl() }
}
