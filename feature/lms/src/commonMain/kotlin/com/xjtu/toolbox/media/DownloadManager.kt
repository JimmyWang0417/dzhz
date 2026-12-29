package com.xjtu.toolbox.media

import com.xjtu.toolbox.util.collapseWhitespace
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.lms.l10n.LmsStrings
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** 并发上限：最多同时下载 3 个。 */
private const val MAX_CONCURRENT_DOWNLOADS = 3

/** 记录说下完了、本机却没有文件时写进失败原因的话。 */
private const val DELETE_PENDING = "等待清理下载文件" // l10n-ignore — 匹配原始数据
internal val MISSING_FILE: String
    get() = LmsStrings.of(AppLocale.current).missingFile

/**
 * 下载管理器：任务队列 / 状态机 / 进度广播。
 *
 * 它就是 [DownloadsHost] 的**本机实现**（Android / 桌面）：屏只认那个窄接口，
 * 浏览器那一份走 `/api/downloads`（见 [DownloadsHost] 的 KDoc）。
 *
 * 一个视频（按去掉签名的地址认，见 `replayDownloadKey`）只有一行任务、一个文件：再排一次就复用那一行。
 * 同一行任务同一时刻最多一个写入协程：开始、暂停、恢复都在 [lock] 里切换，新协程先等旧的退出再写。
 */
class DownloadManager(
    private val store: DownloadTaskStore,
    private val engine: DownloadEngine,
    private val fileSystem: DownloadFileSystem,
    /** 跑下载任务的作用域（Android 传 `Dispatchers.IO + SupervisorJob()`）。 */
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default + SupervisorJob()),
    /** Optional platform duration grant for the lifetime of an explicitly scheduled worker. */
    private val runWorker: suspend (suspend () -> Unit) -> Unit = { it() },
) : DownloadsHost {

    /** 回放视频的保存目录，供界面展示用。别在 UI 里另写一份字符串，改了目录就会不一致。 */
    override val videoDirPath: String get() = fileSystem.downloadRoot

    /** 每行任务当前的写入协程（含已取消、还没退出的那个）。只在 [lock] 里读写。 */
    private val workers = mutableMapOf<Long, Job>()
    // A cancelled generation may still be closing its file when its successor is cancelled too.
    private val pathWriters = mutableMapOf<String, MutableSet<Job>>()
    private val removing = mutableSetOf<Long>()

    /** 排队、开始、暂停、删除这些改任务状态的操作串行做，免得「查完再登记」中间插进另一个。 */
    private val lock = Mutex()

    /** 并发限制。 */
    private val semaphore = Semaphore(MAX_CONCURRENT_DOWNLOADS)

    /** 进度广播。 */
    private val _progressFlow = MutableSharedFlow<DownloadProgress>(extraBufferCapacity = 1)
    val progressFlow: SharedFlow<DownloadProgress> = _progressFlow.asSharedFlow()

    /** 屏只认「有变化」这一个信号（见 [DownloadsHost.changes]）：把真进度流摊平成一发一发。 */
    override val changes: Flow<Unit> get() = progressFlow.map { }

    /** 已经核对过「文件在不在」的已完成行（id + 路径）。 */
    private val verified = HashSet<Pair<Long, String>>()

    private val storageErrors = MutableSharedFlow<String>(extraBufferCapacity = 1)
    override val notices: Flow<String> get() = storageErrors
    private val live = mutableMapOf<Long, DownloadProgress>()
    private val speeds = mutableMapOf<Long, Long>()
    private var recovered = false

    // A failed terminal write must be retried without running the transfer a second time.
    private data class Finish(val status: String, val error: String?)
    private val unsaved = mutableMapOf<Long, Finish>()

    private suspend fun flush(id: Long) {
        val finish = unsaved[id] ?: return
        store.saveCheckpoint(id, live[id], finish.status, finish.error)
        // Terminal status is visible before the worker finishes reporting progress and
        // releasing its background grant. A retry must be able to queue immediately,
        // but pathWriters still keeps the next writer waiting for that final cleanup.
        workers.remove(id)
        unsaved.remove(id)
        live.remove(id)
        speeds.remove(id)
    }

    private suspend fun recover() {
        if (!recovered) {
            for (status in listOf(DownloadStatus.DOWNLOADING, DownloadStatus.PENDING)) {
                store.getByStatus(status).forEach { store.updateStatus(it.id, DownloadStatus.PAUSED) }
            }
            for (task in store.getByStatus(DownloadStatus.CANCELLED)) {
                if (task.errorMessage == DELETE_PENDING && fileSystem.ownsPrivateDownload(task.filePath)) {
                    try {
                        finishRemoval(task)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // 保留取消标记供下次恢复重试，不阻塞其他下载。
                        storageErrors.tryEmit(DOWNLOAD_STORAGE_ERROR)
                    }
                }
            }
            recovered = true
        }
        unsaved.keys.toList().forEach { flush(it) }
    }

    private suspend fun reportStorageFailure(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            storageErrors.emit(DOWNLOAD_STORAGE_ERROR)
        }
    }

    init {
        scope.launch {
            reportStorageFailure { lock.withLock { recover(); store.getCompletedTasks().forEach { verifyCompleted(it) } } }
        }
    }

    /**
     * 记录说下完了、本机却没有文件（换机导入的存档、用户在文件管理里删了）：改成失败，详情页和这里都能重新下载。
     * 每一行只查一次；导入存档后新进来的行在下一次 [snapshot] 时查。调用方持有 [lock]。
     */
    private suspend fun fileProblem(task: DownloadTask): String? {
        val bytes = fileSystem.fileSize(task.filePath)
        return when {
            bytes <= 0L -> MISSING_FILE
            task.fileSize > 0 && bytes != task.fileSize -> LmsStrings.current.downloadManagerFileSizeDiffersDownloadRecord
            else -> null
        }
    }

    private suspend fun verifyCompleted(task: DownloadTask, refresh: Boolean = false): DownloadTask {
        if (task.status != DownloadStatus.COMPLETED || (!refresh && task.id to task.filePath in verified)) return task
        val error = fileProblem(task)
        if (error != null) {
            verified.remove(task.id to task.filePath)
            store.updateStatus(task.id, DownloadStatus.FAILED, error)
            return task.copy(status = DownloadStatus.FAILED, errorMessage = error)
        }
        verified.add(task.id to task.filePath)
        return task
    }

    /**
     * 全表（创建时间倒序）。
     *
     * 屏走 [snapshot]（一次拿任务与计数）；这一条留给测试与别的调用方（`:desktop:test` 的渲染测试就读它）。
     */
    suspend fun getAllTasks(): List<DownloadTask> = readTasks(verify = false)

    /** Reopening a lesson must not advertise a deleted or truncated replay as downloaded. */
    suspend fun replayDownloadStates(activityId: Int): Map<String, String> = lock.withLock {
        recover()
        store.getAll().filter { it.activityId == activityId }
            .map { verifyCompleted(it, refresh = true) }
            .replayDownloadStates(activityId)
    }

    private suspend fun readTasks(verify: Boolean): List<DownloadTask> = lock.withLock {
        recover()
        store.getAll().map { row ->
            val task = if (verify) verifyCompleted(row) else row
            val progress = live[task.id]
            if (progress == null) {
                if (task.downloadSpeed == 0L) task else task.copy(downloadSpeed = 0)
            } else task.copy(
                downloadedSize = progress.downloadedBytes, fileSize = progress.totalBytes,
                downloadSpeed = speeds[task.id] ?: 0,
            )
        }
    }

    suspend fun getTask(id: Long) = lock.withLock {
        recover()
        store.getById(id)?.let { verifyCompleted(it, refresh = true) }
    }

    suspend fun isDownloading(id: Long): Boolean = store.isDownloading(id)

    override suspend fun playbackTask(selected: DownloadTask): DownloadTask? = lock.withLock {
        recover()
        if (selected.status != DownloadStatus.COMPLETED || selected.id in removing) return@withLock null
        val current = store.getById(selected.id) ?: return@withLock null
        // 旧列表行不能打开已替换的任务，即使重用了同一路径。
        if (current.filePath != selected.filePath || current.createTime != selected.createTime ||
            current.activityId != selected.activityId || current.cameraType != selected.cameraType ||
            current.status != DownloadStatus.COMPLETED) return@withLock null
        verifyCompleted(current, refresh = true).takeIf { it.status == DownloadStatus.COMPLETED }
    }

    override suspend fun snapshot(): DownloadsSnapshot {
        val tasks = readTasks(verify = true)
        return DownloadsSnapshot(tasks, DownloadStats(
            tasks.count { it.status == DownloadStatus.DOWNLOADING },
            tasks.count { it.status == DownloadStatus.COMPLETED },
            tasks.count { it.isActive },
        ))
    }

    /**
     * 批量排队，返回每个视频对应的任务 id（顺序同 [videos]）。
     *
     * 同一个视频已经有任务：下完且文件还在的直接返回那一行；其余（失败、暂停、文件丢了）复用那一行换上新地址重排。
     * 新视频才插新行；文件名被别的视频占了就加序号（两路回放都叫「电脑屏幕」时）。
     */
    suspend fun enqueueDownloads(
        courseName: String,
        activityTitle: String,
        activityId: Int,
        videos: List<DownloadItem>,
    ): List<Long> {
        val ids = lock.withLock {
            recover()
            val rows = store.getAll()
            val byKey = rows.filterNot { it.status == DownloadStatus.CANCELLED }.groupBy { com.xjtu.toolbox.lms.replayDownloadKey(it.videoUrl) }
            val taken = rows.mapTo(mutableSetOf()) { it.filePath }
            val scheduled = mutableMapOf<String, Long>()
            val courseDir = joinPath(fileSystem.downloadRoot, sanitizeFileName(courseName))
            fileSystem.ensureDirectory(courseDir)
            // 同一批的重复键也复用第一次排队的任务，避免两个写入者共用同一路径。
            videos.map { item ->
                val key = com.xjtu.toolbox.lms.replayDownloadKey(item.url)
                scheduled[key]?.let { return@map it }
                // 旧版本可能给同一个视频留了几行：认最新的那行
                val existing = byKey[key]?.maxByOrNull { it.createTime }
                when {
                    existing == null -> store.insert(newTask(item, courseDir, courseName, activityTitle, activityId, taken))
                    existing.status == DownloadStatus.COMPLETED && fileProblem(existing) == null -> existing.id
                    existing.status == DownloadStatus.DOWNLOADING || existing.status == DownloadStatus.PENDING -> existing.id
                    else -> existing.id.also { store.requeue(it, item.url) }
                }.also { scheduled[key] = it }
            }
        }
        ids.distinct().forEach { start(it) }
        return ids
    }

    private suspend fun newTask(
        item: DownloadItem, courseDir: String,
        courseName: String, activityTitle: String, activityId: Int, taken: MutableSet<String>,
    ): DownloadTask {
        val cameraLabel = when (item.cameraType) {
            "instructor" -> "教师直播" // l10n-ignore
            "encoder" -> "电脑屏幕" // l10n-ignore
            else -> sanitizeFileName(item.cameraType)
        }
        val base = "${sanitizeFileName(activityTitle)}_$cameraLabel"
        var filePath = joinPath(courseDir, "$base.mp4")
        var n = 2
        // 除了表里有记录的路径，磁盘上已有文件的也要避开：「删除记录、保留文件」后旧视频还在，
        // 同名的新任务落到它上面，引擎会把它当半截续传，拼出前旧后新的文件（#1028）
        while (filePath in taken || filePath in pathWriters || fileSystem.fileSize(filePath) > 0 ||
            fileSystem.fileSize("$filePath.part") > 0 || fileSystem.fileSize("$filePath.part.tag") > 0) {
            filePath = joinPath(courseDir, "${base}_$n.mp4")
            n++
        }
        taken.add(filePath)
        return DownloadTask(
            activityId = activityId,
            courseName = courseName,
            activityTitle = activityTitle,
            cameraType = item.cameraType,
            videoUrl = item.url,
            audioSource = item.cameraType,
            filePath = filePath,
            fileSize = -1,
            downloadedSize = 0,
            status = DownloadStatus.PENDING,
            createTime = nowMillis(),
        )
    }

    /**
     * 让一行任务跑起来：已有活着的写入协程就不再开；刚被暂停、还没退出的那个，新协程先等它退出再写，
     * 同一个文件任何时候最多一个写入者。
     */
    private suspend fun start(taskId: Long) = lock.withLock {
        recover()
        val previous = workers[taskId]
        if (previous != null && previous.isActive && !previous.isCancelled) return@withLock
        val task = store.getById(taskId) ?: return@withLock
        if (task.status == DownloadStatus.COMPLETED || task.status == DownloadStatus.CANCELLED) return@withLock
        if (task.status != DownloadStatus.PENDING) store.updateStatus(taskId, DownloadStatus.PENDING)
        val writers = pathWriters.getOrPut(task.filePath) { mutableSetOf() }
        val earlier = writers.toList()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            runWorker {
                earlier.forEach { it.join() }
                semaphore.withPermit { reportStorageFailure { executeDownload(taskId) } }
            }
        }
        workers[taskId] = job
        writers.add(job)
        job.invokeOnCompletion {
            scope.launch {
                lock.withLock {
                    if (workers[taskId] === job) workers.remove(taskId)
                    writers.remove(job)
                    if (writers.isEmpty()) pathWriters.remove(task.filePath)
                }
            }
        }
        job.start()
    }

    /** 执行实际下载（断点续传由 [engine] 自己认临时文件）—— 这里只管状态与进度。 */
    private suspend fun executeDownload(taskId: Long) {
        val task = lock.withLock {
            currentCoroutineContext().ensureActive()
            val row = store.getById(taskId) ?: return
            if (row.status != DownloadStatus.PENDING) return
            store.updateStatus(taskId, DownloadStatus.DOWNLOADING)
            row
        }
        emitProgress(taskId, 0, -1, DownloadStatus.DOWNLOADING)
        var lastWrite = TimeSource.Monotonic.markNow()
        var lastBytes = -1L
        val outcome = try {
            engine.download(DownloadRequest(url = task.videoUrl, filePath = task.filePath, expectedSize = task.fileSize)) { downloaded, total ->
                val elapsed = lastWrite.elapsedNow().inWholeMilliseconds
                val publish = lastBytes < 0 || elapsed >= 1000
                lock.withLock {
                    currentCoroutineContext().ensureActive()
                    live[taskId] = DownloadProgress(taskId, downloaded, total,
                        if (total > 0) downloaded.toFloat() / total else 0f, DownloadStatus.DOWNLOADING)
                    if (publish) {
                        if (lastBytes >= 0) {
                            speeds[taskId] = (downloaded - lastBytes).coerceAtLeast(0) * 1000 / elapsed
                            store.updateProgress(taskId, downloaded, total)
                        }
                        lastBytes = downloaded
                        lastWrite = TimeSource.Monotonic.markNow()
                    }
                }
                if (publish) emitProgress(taskId, downloaded, total, DownloadStatus.DOWNLOADING)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val progress = lock.withLock {
                currentCoroutineContext().ensureActive()
                val latest = live[taskId]
                unsaved[taskId] = Finish(DownloadStatus.FAILED, FriendlyError.of(error, LmsStrings.current.downloadAction))
                flush(taskId)
                latest
            }
            emitProgress(taskId, progress?.downloadedBytes ?: task.downloadedSize,
                progress?.totalBytes ?: task.fileSize, DownloadStatus.FAILED)
            return
        }
        lock.withLock {
            currentCoroutineContext().ensureActive()
            live[taskId] = DownloadProgress(taskId, outcome.downloadedBytes, outcome.totalBytes, 1f, DownloadStatus.COMPLETED)
            unsaved[taskId] = Finish(DownloadStatus.COMPLETED, null)
            flush(taskId)
            verified.add(taskId to task.filePath)
        }
        emitProgress(taskId, outcome.downloadedBytes, outcome.totalBytes, DownloadStatus.COMPLETED)
    }

    /** 暂停下载：先落状态再取消写入协程；不等它退出（下次开始时新协程会等）。 */
    override suspend fun pauseDownload(taskId: Long) {
        lock.withLock {
            val task = store.getById(taskId) ?: return
            if (!task.isActive) return
            if (taskId in unsaved) return flush(taskId)
            store.saveCheckpoint(taskId, live[taskId], DownloadStatus.PAUSED, null)
            live.remove(taskId)
            speeds.remove(taskId)
            workers[taskId]?.cancel()
        }
        emitProgress(taskId, -1, -1, DownloadStatus.PAUSED)
    }

    /** 恢复下载。 */
    override suspend fun resumeDownload(taskId: Long) = start(taskId)

    /** 取消下载：删记录、删文件（没有别的任务指着同一个文件时）。 */
    override suspend fun cancelDownload(taskId: Long) = removeTask(taskId, deleteFile = true, allowDownloading = true)

    /** 暂停所有下载（排队中的也停，免得名额一空它们就接着开始）。 */
    override suspend fun pauseAll() {
        store.getActiveTasks()
            .filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.PENDING }
            .forEach { pauseDownload(it.id) }
    }

    /** 恢复所有下载。 */
    override suspend fun resumeAll() {
        lock.withLock { recover(); store.getActiveTasks() }
            .filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.PENDING }
            .forEach { start(it.id) }
    }

    /** 取消所有下载。 */
    override suspend fun cancelAll() {
        store.getActiveTasks().forEach { cancelDownload(it.id) }
    }

    /** 删除已完成的任务记录（不动文件）。 */
    suspend fun deleteCompleted() {
        lock.withLock { store.deleteCompleted() }
    }

    /**
     * 删除单个任务记录。正在下载的不删（要删先暂停或走 [cancelDownload]；服务端据此回 409）。
     * 失败时也可能已有正式文件（例如复核大小不符）。仅移除记录时只清理失败任务的临时分片。
     */
    override suspend fun deleteTask(taskId: Long, deleteFile: Boolean) =
        removeTask(taskId, deleteFile, allowDownloading = false)

    private suspend fun finishRemoval(task: DownloadTask) {
        val path = task.filePath
        if (!store.hasOtherTaskAtPath(path, task.id)) {
            engine.discardPartial(path)
            check(fileSystem.deleteFile(path)) { LmsStrings.current.downloadManagerCouldNotDeleteDownloadedFiles }
        }
        store.deleteById(task.id)
        verified.remove(task.id to path)
    }

    private suspend fun removeTask(taskId: Long, deleteFile: Boolean, allowDownloading: Boolean) = withContext(NonCancellable) {
        val pending = lock.withLock {
            recover()
            val task = store.getById(taskId) ?: return@withContext
            if (taskId in removing || (!allowDownloading && store.isDownloading(taskId))) return@withContext
            if (!deleteFile && (task.status == DownloadStatus.COMPLETED || task.status == DownloadStatus.FAILED)) {
                // 复核失败不等于用户授权删除正式文件。清理失败时保留记录供重试。
                if (task.status == DownloadStatus.FAILED && !store.hasOtherTaskAtPath(task.filePath, taskId)) {
                    engine.discardPartial(task.filePath)
                }
                if (allowDownloading) store.deleteById(taskId)
                else if (!store.deleteUnlessDownloading(taskId)) return@withContext
                verified.remove(task.id to task.filePath)
                return@withLock null
            }
            // Keep the path reserved in persistent storage until its final writer and cleanup finish.
            store.updateStatus(taskId, DownloadStatus.CANCELLED, DELETE_PENDING)
            live.remove(taskId)
            speeds.remove(taskId)
            unsaved.remove(taskId)
            workers[taskId]?.cancel()
            // 旧记录可能共用路径。仍有其他记录时只删这一行，不能等另一条下载结束。
            if (store.hasOtherTaskAtPath(task.filePath, taskId)) {
                store.deleteById(taskId)
                verified.remove(taskId to task.filePath)
                return@withLock null
            }
            removing.add(taskId)
            task to pathWriters[task.filePath].orEmpty().toList()
        }
        if (pending != null) {
            val (task, jobs) = pending
            jobs.forEach { it.join() }
            lock.withLock {
                try {
                    finishRemoval(task)
                } finally {
                    removing.remove(taskId)
                }
            }
        }
        emitProgress(taskId, -1, -1, DownloadStatus.CANCELLED)
    }

    /** 计数那三个数（[snapshot] 与屏上那一行都读它）。 */
    suspend fun getDownloadStats(): DownloadStats {
        val downloading = store.getDownloadingCount()
        val completed = store.getCompletedCount()
        val active = store.getActiveCount()
        return DownloadStats(downloading, completed, active)
    }

    /** 发出进度更新。 */
    private suspend fun emitProgress(taskId: Long, downloaded: Long, total: Long, status: String) {
        val progress = if (total > 0 && downloaded >= 0) downloaded.toFloat() / total else 0f
        _progressFlow.emit(
            DownloadProgress(
                taskId = taskId,
                downloadedBytes = downloaded,
                totalBytes = total,
                progress = progress,
                status = status,
            ),
        )
    }

    /** 清理文件名中的非法字符；全由点组成的名字（`.`、`..`）换成下划线，否则拼成目录会落到 downloadRoot 之外。 */
    private fun sanitizeFileName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .collapseWhitespace()
        return if (cleaned.isNotEmpty() && cleaned.all { it == '.' }) "_" else cleaned
    }
}

/** `File(base, name).absolutePath` 的等价物：目录段为空时不留一条多余的 `/`。 */
private fun joinPath(base: String, name: String): String =
    if (name.isEmpty()) base else "$base/$name"

private fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()
