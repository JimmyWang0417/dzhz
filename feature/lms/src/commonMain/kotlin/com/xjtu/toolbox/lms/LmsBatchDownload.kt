package com.xjtu.toolbox.lms

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * 思源学堂批量下载（活动列表页的「批量下载」按钮），取数与落盘走 [LmsSource] 端口。
 *
 * 和桌面版不同的地方（照旧）：
 * - Android 上统一落在公共「下载/XJTUToolBox/课程名/」，按活动存放时再分一层活动名，
 *   走 MediaStore，不要存储权限，系统文件管理器里直接看得到（那是 `AppLmsSink` 的事）；
 * - 回放视频不在这里下：动辄几百 MB，交给已有的下载管理（能暂停、断点续传、看进度）——
 *   桌面端没有那个队列 ⇒ `supportsVideoQueue = false`，对话框不露出那一档；
 * - 任务挂在进程级作用域上，离开页面不中断，回到页面接着看进度。
 */
object LmsBatchDownload {

    private const val TAG = "LmsBatchDownload"
    private const val CONCURRENCY = 3

    data class Options(
        /** true：每个活动一个子文件夹；false：全放在课程文件夹下。 */
        val perActivityFolder: Boolean = true,
        /** 活动附件（课件本身、作业题目附件）。 */
        val uploads: Boolean = true,
        /** 我提交的作业文件。 */
        val submissions: Boolean = true,
        /** 老师批阅后的标注文件。 */
        val marked: Boolean = false,
        /** 课程回放：加入本端下载队列（Android 有；桌面不支持 ⇒ 由 [LmsSource.supportsVideoQueue] 挡在对话框外）。 */
        val replays: Boolean = false,
    )

    sealed interface State {
        data object Idle : State
        data class Collecting(val courseName: String, val done: Int, val total: Int, val current: String) : State
        data class Downloading(
            val courseName: String,
            val done: Int,
            val total: Int,
            val failed: Int,
            val current: String,
        ) : State
        data class Finished(
            val courseName: String,
            val ok: Int,
            val failed: Int,
            /** 学堂已关闭下载（活动结束后 /blob 403）的文件数，单独报，免得用户以为是网不好。 */
            val forbidden: Int,
            val videosQueued: Int,
            val cancelled: Boolean,
            /** 详情没拉到的活动数：它们的附件根本没进清单，断网时别报成「没有可下载的文件」（#1008）。 */
            val detailFailed: Int = 0,
            val unrecorded: Int = 0,
            val videosFailed: Int = 0,
        ) : State
    }

    private val queue = Queue(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    val state get() = queue.state
    val isRunning get() = queue.isRunning
    fun cancel() = queue.cancel()
    fun dismiss() = queue.dismiss()

    internal class Queue(private val scope: CoroutineScope) {
        private val progress = MutableStateFlow<State>(State.Idle)
        val state: StateFlow<State> = progress.asStateFlow()
        private val serial = Mutex()
        private var job: Job? = null
        val isRunning get() = synchronizedBlock(this) { job?.isCancelled == false }

        fun cancel() {
            synchronizedBlock(this) { job }?.cancel()
        }

        fun dismiss() = synchronizedBlock(this) {
            if (job == null) progress.value = State.Idle
        }

        fun start(source: LmsSource, courseName: String, activities: List<LmsActivity>, options: Options) {
            if (activities.isEmpty()) return
            val next = synchronizedBlock(this) {
                if (job?.isCancelled == false) return@synchronizedBlock null
                var result = State.Finished(courseName, 0, 0, 0, 0, cancelled = true)
                // 旧任务收到取消后仍可能在收尾。后继等它释放选择器，进度只认最新任务。
                val task = scope.launch(start = CoroutineStart.LAZY) {
                    val owner = coroutineContext[Job]
                    serial.withLock {
                        runBatch(source, courseName, activities, options) { step ->
                            synchronizedBlock(this@Queue) {
                                if (step is State.Finished) result = step
                                else if (owner === job) progress.value = step
                            }
                        }
                    }
                }
                job = task
                progress.value = State.Collecting(courseName, 0, activities.size, activities.first().title)
                task.invokeOnCompletion {
                    synchronizedBlock(this) {
                        if (job === task) {
                            job = null
                            progress.value = result
                        }
                    }
                }
                task
            }
            next?.start()
        }
    }

    fun start(
        source: LmsSource,
        courseName: String,
        activities: List<LmsActivity>,
        options: Options,
    ) = queue.start(source, courseName, activities, options)

    private suspend fun runBatch(
        source: LmsSource,
        courseName: String,
        activities: List<LmsActivity>,
        options: Options,
        publish: (State) -> Unit,
    ) = coroutineScope {
        val course = sanitize(courseName)
        var cancelled = false
        var ok = 0
        var failed = 0
        var forbidden = 0
        var videos = 0
        var videosFailed = 0
        var detailFailed = 0
        var unrecorded = 0
        try {
            // ① 收集
            val files = mutableListOf<LmsDownloadJob>()
            val videoJobs = mutableListOf<Pair<LmsActivity, List<LmsReplayVideo>>>()
            activities.forEachIndexed { i, brief ->
                ensureActive()
                publish(State.Collecting(courseName, i, activities.size, brief.title))
                val detail = try {
                    source.activityDetail(brief.id, brief)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "detail ${brief.id} failed", e)
                    detailFailed++
                    return@forEachIndexed
                }
                val folder = when {
                    source.chooseDownloadLocation -> ""
                    options.perActivityFolder -> "$course/${sanitize(detail.title)}"
                    else -> course
                }
                collect(detail, folder, options, files)
                if (options.replays && source.supportsVideoQueue) {
                    val recordings = when (detail.type) {
                        LmsActivityType.LESSON -> detail.replayVideos
                        LmsActivityType.LECTURE_LIVE -> detail.liveReplayVideos
                        else -> emptyList()
                    }
                    val keys = mutableSetOf<String>()
                    val downloadable = recordings.filter { source.replayQueueKey(detail.id, it)?.let(keys::add) == true }
                    if (downloadable.isNotEmpty()) videoJobs += detail to downloadable
                }
            }

            // 同一个文件夹里重名的加序号，免得后一个把前一个顶掉（系统会自动改名成 xx (1)，但登记的记录会乱）
            val unique = dedupe(files)

            // ② 下载附件
            var done = 0
            val total = unique.size
            publish(State.Downloading(courseName, 0, total, 0, ""))
            val lock = Mutex()
            suspend fun save(f: LmsDownloadJob) {
                ensureActive()
                lock.withLock { publish(State.Downloading(courseName, done, total, failed, f.name)) }
                val result = try {
                    source.saveDownload(f)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    LmsDownloadResult.Failed
                }
                lock.withLock {
                    done++
                    when (result) {
                        LmsDownloadResult.Ok -> ok++
                        LmsDownloadResult.SavedWithoutRecord -> { ok++; unrecorded++ }
                        LmsDownloadResult.Forbidden -> { forbidden++; failed++ }
                        LmsDownloadResult.Failed -> failed++
                    }
                    publish(State.Downloading(courseName, done, total, failed, f.name))
                }
            }
            if (source.chooseDownloadLocation) {
                for (file in unique) save(file)
            } else {
                val gate = Semaphore(CONCURRENCY)
                coroutineScope {
                    unique.map { file -> async { gate.withPermit { save(file) } } }.awaitAll()
                }
            }

            // ③ 回放交给本端的下载队列
            videoJobs.forEach { (act, list) ->
                ensureActive()
                try {
                    val queued = source.queueReplayVideos(courseName, act.title, act.id, list).coerceIn(0, list.size)
                    videos += queued
                    videosFailed += list.size - queued
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    videosFailed += list.size
                    Log.w(TAG, "enqueue replay ${act.id} failed", failure)
                }
            }
            ensureActive()
        } catch (e: CancellationException) {
            cancelled = true
            throw e
        } finally {
            publish(State.Finished(courseName, ok, failed, forbidden, videos, cancelled, detailFailed, unrecorded, videosFailed))
        }
    }

    internal fun collect(detail: LmsActivity, folder: String, options: Options, out: MutableList<LmsDownloadJob>) {
        when (detail.type) {
            LmsActivityType.HOMEWORK -> {
                if (options.uploads) detail.uploads.forEach { out += LmsDownloadJob(it.name, it.type, folder, upload = it) }
                val subs = detail.submissionList
                if (options.submissions && subs != null) {
                    (subs.uploads + subs.list.flatMap { it.uploads })
                        .distinctBy { it.id to it.name }
                        .forEach { out += LmsDownloadJob("提交_${it.name}", it.type, folder, upload = it.copy(attachmentUrl = "")) } // l10n-ignore
                }
                if (options.marked && subs != null) {
                    subs.list.flatMap { it.uploads }.filter { it.attachmentUrl.isNotBlank() }.forEach {
                        // 不带原类型（mimeType 空），由落盘实现按扩展名猜。
                        out += LmsDownloadJob(markedName(it.name), "", folder, url = it.attachmentUrl)
                    }
                }
            }
            else -> if (options.uploads) detail.uploads.forEach { out += LmsDownloadJob(it.name, it.type, folder, upload = it) }
        }
    }

    private fun markedName(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) "批阅_${name.substring(0, dot)}_批阅${name.substring(dot)}" else "批阅_${name}_批阅" // l10n-ignore
    }

    internal fun dedupe(files: List<LmsDownloadJob>): List<LmsDownloadJob> {
        val used = mutableSetOf<String>()
        val counters = mutableMapOf<String, Int>()
        return files.map { f ->
            val name = sanitize(f.name)
            fun key(candidate: String) = "${f.folder}/$candidate".lowercase()
            val original = key(name)
            var candidate = name
            var n = counters[original] ?: 1
            // 原文件也可能自带「 (2)」，生成的名称同样要占位。
            while (!used.add(key(candidate))) {
                n++
                val dot = name.lastIndexOf('.')
                candidate = if (dot > 0) "${name.substring(0, dot)} ($n)${name.substring(dot)}" else "$name ($n)"
            }
            counters[original] = n
            f.copy(name = candidate)
        }
    }

    /** 文件名里不能有的字符换成下划线，首尾的空白和点去掉。 */
    internal fun sanitize(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]+"""), "_").trim().trim('.').ifBlank { "file" }.take(120)
}