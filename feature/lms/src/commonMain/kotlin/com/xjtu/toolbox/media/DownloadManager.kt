package com.xjtu.toolbox.media

import com.xjtu.toolbox.util.collapseWhitespace
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.lms.l10n.LmsStrings
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

/** 并发上限：最多同时下载 3 个。 */
private const val MAX_CONCURRENT_DOWNLOADS = 3

/** 记录说下完了、本机却没有文件时写进失败原因的话。 */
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

    /** 排队、开始、暂停、删除这些改任务状态的操作串行做，免得「查完再登记」中间插进另一个。 */
    private val lock = Mutex()

    /** 并发限制。 */
    private val semaphore = Semaphore(MAX_CONCURRENT_DOWNLOADS)

    /** 进度广播。 */
    private val _progressFlow = MutableSharedFlow<DownloadProgress>(extraBufferCapacity = 1)
    val progressFlow: SharedFlow<DownloadProgress> = _progressFlow.asSharedFlow()

    /** 屏只认「有变化」这一个信号（见 [DownloadsHost.changes]）：把真进度流摊平成一发一发。 */
    override val changes: Flow<Unit> get() = progressFlow.map { }

    init {
        scope.launch {
            lock.withLock {
                // 上次进程退出时还在下的：置成暂停，等用户点继续
                store.getByStatus(DownloadStatus.DOWNLOADING).forEach { store.updateStatus(it.id, DownloadStatus.PAUSED) }
                verifyCompleted()
            }
        }
    }

    /**
     * 记录说下完了、本机却没有文件（换机导入的存档、用户在文件管理里删了）：改成失败，详情页和这里都能重新下载。
     * 文件可能在进程存活期间被清理或截断，不能复用上次核对结果。调用方持有 [lock]。
     */
    private suspend fun verifyCompleted(activityId: Int? = null) {
        store.getCompletedTasks().forEach { task ->
            if (activityId != null && task.activityId != activityId) return@forEach
            if (!hasCompleteFile(task)) {
                store.updateStatus(task.id, DownloadStatus.FAILED, MISSING_FILE)
            }
        }
    }

    private suspend fun hasCompleteFile(task: DownloadTask): Boolean {
        val size = fileSystem.fileSize(task.filePath)
        return size > 0L && size >= maxOf(task.fileSize, task.downloadedSize)
    }

    /**
     * 全表（创建时间倒序）。
     *
     * 屏走 [snapshot]（一次拿任务与计数）；这一条留给测试与别的调用方（`:desktop:test` 的渲染测试就读它）。
     */
    suspend fun getAllTasks(): List<DownloadTask> = store.getAll()

    suspend fun getTask(id: Long): DownloadTask? = store.getById(id)

    suspend fun isDownloading(id: Long): Boolean = store.isDownloading(id)

    /** 一次快照（任务全表 + 计数）：屏上的列表与那一行计数都读它。 */
    override suspend fun snapshot(): DownloadsSnapshot {
        lock.withLock { verifyCompleted() }
        return DownloadsSnapshot(tasks = getAllTasks(), stats = getDownloadStats())
    }

    /** Reopening a lesson must not advertise a deleted or truncated replay as downloaded. */
    suspend fun replayDownloadStates(activityId: Int): Map<String, String> = lock.withLock {
        verifyCompleted(activityId)
        store.getAll().filter { it.activityId == activityId }.replayDownloadStates(activityId)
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
            val rows = store.getAll()
            val byKey = rows.groupBy { com.xjtu.toolbox.lms.replayDownloadKey(it.videoUrl) }
            // 路径 → 占着它的视频
            val taken = HashMap<String, String>()
            rows.forEach { taken[it.filePath] = com.xjtu.toolbox.lms.replayDownloadKey(it.videoUrl) }
            val courseDir = joinPath(fileSystem.downloadRoot, sanitizeFileName(courseName))
            fileSystem.ensureDirectory(courseDir)
            // 同一批的重复键也复用第一次排队的任务，避免两个写入者共用同一路径。
            val batchIds = mutableMapOf<String, Long>()
            videos.map { item ->
                val key = com.xjtu.toolbox.lms.replayDownloadKey(item.url)
                batchIds.getOrPut(key) {
                    // 旧版本可能给同一个视频留了几行：认最新的那行
                    val existing = byKey[key]?.maxByOrNull { it.createTime }
                    when {
                        existing == null -> store.insert(newTask(item, key, courseDir, courseName, activityTitle, activityId, taken))
                        existing.status == DownloadStatus.COMPLETED && hasCompleteFile(existing) -> existing.id
                        existing.status == DownloadStatus.DOWNLOADING || existing.status == DownloadStatus.PENDING -> existing.id
                        else -> existing.id.also { store.requeue(it, item.url) }
                    }
                }
            }
        }
        ids.distinct().forEach { start(it) }
        return ids
    }

    private suspend fun newTask(
        item: DownloadItem, key: String, courseDir: String,
        courseName: String, activityTitle: String, activityId: Int, taken: HashMap<String, String>,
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
        while (taken[filePath].let { it != null && it != key } || (taken[filePath] == null && fileSystem.fileSize(filePath) > 0)) {
            filePath = joinPath(courseDir, "${base}_$n.mp4")
            n++
        }
        taken[filePath] = key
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
        val previous = workers[taskId]
        if (previous != null && previous.isActive && !previous.isCancelled) return@withLock
        val task = store.getById(taskId) ?: return@withLock
        if (task.status == DownloadStatus.COMPLETED || task.status == DownloadStatus.CANCELLED) return@withLock
        if (task.status != DownloadStatus.PENDING) store.updateStatus(taskId, DownloadStatus.PENDING)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            semaphore.withPermit {
                try {
                    runWorker { executeDownload(taskId) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    // 租约申请可能在执行器启动前失败；释放阶段的异常不能覆盖已完成或暂停的状态。
                    val pending = lock.withLock status@{
                        val row = store.getById(taskId)
                        if (row?.status != DownloadStatus.PENDING) return@status null
                        store.updateStatus(taskId, DownloadStatus.FAILED, FriendlyError.of(failure, LmsStrings.of(AppLocale.current).actionDownload))
                        row
                    }
                    if (pending != null) emitProgress(taskId, pending.downloadedSize, pending.fileSize, DownloadStatus.FAILED)
                }
            }
        }
        workers[taskId] = job
        job.invokeOnCompletion {
            scope.launch { lock.withLock { if (workers[taskId] === job) workers.remove(taskId) } }
        }
        job.start()
    }

    /** 执行实际下载（断点续传由 [engine] 自己认临时文件）—— 这里只管状态与进度。 */
    private suspend fun executeDownload(taskId: Long) {
        val task = store.getById(taskId) ?: return
        // 排队期间被暂停、删掉、或者已经下完：不再开始
        if (task.status != DownloadStatus.PENDING) return
        try {
            store.updateStatus(taskId, DownloadStatus.DOWNLOADING)
            emitProgress(taskId, 0, -1, DownloadStatus.DOWNLOADING)

            var lastSpeedAt = nowMillis()
            var lastSpeedBytes = -1L
            val outcome = engine.download(DownloadRequest(url = task.videoUrl, filePath = task.filePath)) { downloaded, total ->
                store.updateProgress(taskId, downloaded, total)
                emitProgress(taskId, downloaded, total, DownloadStatus.DOWNLOADING)
                val now = nowMillis()
                // 第一发是续传起点，从它开始算速度，不把旧字节算进来
                if (lastSpeedBytes < 0) {
                    lastSpeedBytes = downloaded
                    lastSpeedAt = now
                } else if (now - lastSpeedAt > 1000) {
                    store.updateSpeed(taskId, (downloaded - lastSpeedBytes) * 1000 / (now - lastSpeedAt))
                    lastSpeedAt = now
                    lastSpeedBytes = downloaded
                }
            }

            store.updateProgress(taskId, outcome.downloadedBytes, outcome.totalBytes)
            store.updateStatus(taskId, DownloadStatus.COMPLETED)
            emitProgress(taskId, outcome.downloadedBytes, outcome.totalBytes, DownloadStatus.COMPLETED)
        } catch (e: CancellationException) {
            // 暂停 / 取消：状态由发起方写（pause 写 paused，cancel 删记录），这里只把取消原样抛出去，绝不能落到「失败」
            throw e
        } catch (e: Exception) {
            store.updateStatus(taskId, DownloadStatus.FAILED, FriendlyError.of(e, LmsStrings.of(AppLocale.current).actionDownload))
            emitProgress(taskId, task.downloadedSize, task.fileSize, DownloadStatus.FAILED)
        }
    }

    /** 暂停下载：先落状态再取消写入协程；不等它退出（下次开始时新协程会等）。 */
    override suspend fun pauseDownload(taskId: Long) {
        lock.withLock {
            val task = store.getById(taskId) ?: return
            if (!task.isActive) return
            store.updateStatus(taskId, DownloadStatus.PAUSED)
            workers[taskId]?.cancel()
        }
        emitProgress(taskId, -1, -1, DownloadStatus.PAUSED)
    }

    /** 恢复下载。 */
    override suspend fun resumeDownload(taskId: Long) = start(taskId)

    /** 取消下载：删记录、删文件（没有别的任务指着同一个文件时）。 */
    override suspend fun cancelDownload(taskId: Long) = removeTask(taskId, deleteFile = true, cancelActive = true)

    /** 暂停所有下载（排队中的也停，免得名额一空它们就接着开始）。 */
    override suspend fun pauseAll() {
        store.getActiveTasks()
            .filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.PENDING }
            .forEach { pauseDownload(it.id) }
    }

    /** 恢复所有下载。 */
    override suspend fun resumeAll() {
        store.getActiveTasks()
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
     * 没下完的（等待、暂停、失败）半截文件一律删；下完的按 [deleteFile] 决定。
     */
    override suspend fun deleteTask(taskId: Long, deleteFile: Boolean) =
        removeTask(taskId, deleteFile, cancelActive = false)

    private suspend fun removeTask(taskId: Long, deleteFile: Boolean, cancelActive: Boolean) {
        val worker = lock.withLock {
            val task = store.getById(taskId) ?: return
            if (cancelActive) {
                store.deleteById(taskId)
            } else if (!store.deleteUnlessDownloading(taskId)) {
                return
            }
            workers.remove(taskId)?.also { it.cancel() }.let { it to task }
        }
        val (job, task) = worker
        // 等写入协程真退出再删文件，不然它可能又把文件写出来
        job?.join()
        emitProgress(taskId, -1, -1, DownloadStatus.CANCELLED)
        if (!deleteFile && task.status == DownloadStatus.COMPLETED) return
        // 旧版本可能有几行指着同一个文件：还有别的行用着就不删
        lock.withLock {
            if (store.existsByFilePath(task.filePath) || !fileSystem.ownsPrivateDownload(task.filePath)) return
            engine.discardPartial(task.filePath)
            if (fileSystem.ownsPrivateDownload(task.filePath)) fileSystem.deleteFile(task.filePath)
        }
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
