package com.xjtu.toolbox.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** `:core` 的 [DownloadManager]（队列 / 状态机）在两个假端口上的行为。 */
class DownloadManagerTest {
    @Test
    fun coalescesRapidProgressAndCheckpointsPause() = runTest {
        val rows = FakeStore()
        var checkpoints = 0
        val store = object : DownloadTaskStore by rows {
            override suspend fun updateProgress(id: Long, downloadedSize: Long, fileSize: Long) {
                error("burst should not write each chunk")
            }
            override suspend fun updateSpeed(id: Long, speed: Long) = error("speed must stay in memory")
            override suspend fun saveCheckpoint(id: Long, progress: DownloadProgress?, status: String, error: String?) {
                checkpoints++
                rows.saveCheckpoint(id, progress, status, error)
            }
        }
        val gate = CompletableDeferred<Unit>()
        val manager = DownloadManager(store, FakeEngine { _, progress ->
            repeat(100) { progress(it.toLong(), 200) }
            gate.await()
            DownloadOutcome(200, 200)
        }, FakeFileSystem(), this)
        val id = manager.enqueueDownloads("课", "讲", 1, listOf(DownloadItem("encoder", "key"))).single()
        runCurrent()
        assertEquals(99L, manager.snapshot().tasks.single().downloadedSize)
        assertEquals(0, checkpoints)
        manager.pauseDownload(id)
        advanceUntilIdle()
        assertEquals(1, checkpoints)
        assertEquals(99L, rows.rows.single().downloadedSize)
        assertEquals(DownloadStatus.PAUSED, rows.rows.single().status)
    }

    @Test
    fun failedCompletionCanRetryWithoutAnotherTransfer() = runTest {
        val rows = FakeStore()
        var fail = true
        val store = object : DownloadTaskStore by rows {
            override suspend fun saveCheckpoint(id: Long, progress: DownloadProgress?, status: String, error: String?) {
                check(!fail)
                rows.saveCheckpoint(id, progress, status, error)
            }
        }
        val fs = FakeFileSystem()
        val engine = FakeEngine { request, progress ->
            progress(19, 20)
            fs.sizes[request.filePath] = 20
            DownloadOutcome(20, 20)
        }
        val manager = DownloadManager(store, engine, fs, this)
        val notices = mutableListOf<String>()
        val collector = launch { manager.notices.collect { notices.add(it) } }
        manager.enqueueDownloads("课", "讲", 1, listOf(DownloadItem("encoder", "key")))
        advanceUntilIdle()
        assertEquals(listOf(DOWNLOAD_STORAGE_ERROR), notices)
        assertEquals(DownloadStatus.DOWNLOADING, rows.rows.single().status)
        fail = false
        val done = manager.snapshot().tasks.single()
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertEquals(20L, done.downloadedSize)
        assertEquals(1, engine.requests.size)
        collector.cancel()
    }


    @Test
    fun `排队：文件名消毒、课程目录、初始状态与搬迁前逐字一致`() = runTest {
        val store = FakeStore()
        val fs = FakeFileSystem()
        val engine = FakeEngine { _, onProgress ->
            onProgress(0, 100)
            DownloadOutcome(100, 100)
        }
        val manager = DownloadManager(store, engine, fs, scope = this)

        val ids = manager.enqueueDownloads(
            courseName = "数据结构/示例:课",
            activityTitle = "第 3 讲   回放",
            activityId = 42,
            videos = listOf(
                DownloadItem("instructor", "http://example.invalid/a.mp4"),
                DownloadItem("encoder", "http://example.invalid/b.mp4"),
            ),
        )
        advanceUntilIdle()

        assertEquals(listOf(1L, 2L), ids, "两条任务各拿到一个自增 id")
        assertEquals(
            setOf(
                "/fake/ClassReplay/数据结构_示例_课/第 3 讲 回放_教师直播.mp4",
                "/fake/ClassReplay/数据结构_示例_课/第 3 讲 回放_电脑屏幕.mp4",
            ),
            store.rows.map { it.filePath }.toSet(),
        )
        assertEquals(
            listOf("/fake/ClassReplay/数据结构_示例_课"),
            fs.directories.distinct(),
            "课程目录在排队时就建出来（搬迁前那句 mkdirs()，每条机位各来一次）",
        )
        val done = store.rows.single { it.cameraType == "instructor" }
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertEquals(100L, done.downloadedSize)
        assertEquals(100L, done.fileSize)
        assertEquals(42, done.activityId)
        assertEquals("数据结构/示例:课", done.courseName, "库里存的是原名，消毒只用于文件名")
        assertEquals("instructor", done.audioSource, "audioSource 仍是机位占位（与搬迁前同一个字）")
        assertEquals("http://example.invalid/a.mp4", done.videoUrl)
    }

    @Test
    fun `执行器抛异常：状态落 failed 且写进 errorMessage，不吞进度事件`() = runBlocking {
        val store = FakeStore()
        val engine = FakeEngine { _, _ -> throw IllegalStateException("HTTP 500: boom") }
        // 不用 `runTest`：进度流 replay = 0，收集器必须在发出前订上；Unconfined 让订阅与投递同步发生。
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = DownloadManager(store, engine, FakeFileSystem(), scope = scope)

        val events = mutableListOf<DownloadProgress>()
        val collector = scope.launch(Dispatchers.Unconfined) {
            manager.progressFlow.collect { events.add(it) }
        }

        val id = manager.enqueueDownloads("课", "活动", 1, listOf(DownloadItem("instructor", "u"))).single()

        val row = store.rows.single { it.id == id }
        assertEquals(DownloadStatus.FAILED, row.status)
        assertTrue(row.errorMessage?.isNotBlank() == true, "失败原因要写进记录：${row.errorMessage}")
        assertEquals(
            listOf(DownloadStatus.DOWNLOADING, DownloadStatus.FAILED),
            events.map { it.status },
        )
        collector.cancel()
    }

    @Test
    fun `暂停：状态先落 paused，再取消那个协程（绝不落 failed）`() = runTest {
        val store = FakeStore()
        val gate = CompletableDeferred<Unit>()
        val engine = FakeEngine { _, onProgress ->
            onProgress(0, 200)
            gate.await()
            DownloadOutcome(200, 200)
        }
        val manager = DownloadManager(store, engine, FakeFileSystem(), scope = this)

        val id = manager.enqueueDownloads("课", "活动", 1, listOf(DownloadItem("instructor", "u"))).single()
        runCurrent() // 让任务跑到 gate.await()

        manager.pauseDownload(id)
        advanceUntilIdle()

        val row = store.rows.single { it.id == id }
        assertEquals(DownloadStatus.PAUSED, row.status)
        assertTrue(row.errorMessage.isNullOrBlank(), "暂停不是失败，errorMessage 不该被写")
        assertEquals(0L, row.downloadedSize, "被取消的那一次没有走完，字节数没被改写成「完成」")
    }

    @Test
    fun `恢复：把暂停的任务重新排进队列并跑完`() = runTest {
        val store = FakeStore()
        var failFirst = true
        val engine = FakeEngine { _, onProgress ->
            if (failFirst) {
                failFirst = false
                throw IllegalStateException("第一次失败")
            }
            onProgress(0, 50)
            DownloadOutcome(50, 50)
        }
        val manager = DownloadManager(store, engine, FakeFileSystem(), scope = this)

        val id = manager.enqueueDownloads("课", "活动", 1, listOf(DownloadItem("instructor", "u"))).single()
        advanceUntilIdle()
        assertEquals(DownloadStatus.FAILED, store.rows.single().status)

        manager.resumeDownload(id)
        advanceUntilIdle()

        val row = store.rows.single { it.id == id }
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertTrue(row.errorMessage == null, "成功后失败原因要被清掉（与搬迁前那条 UPDATE 同一语义）")
    }

    @Test
    fun `取消：删文件 + 删记录；删除任务：按状态与 deleteFile 决定动不动文件`() = runTest {
        val store = FakeStore()
        val fs = FakeFileSystem()
        // u3 一直挂着（下载中），用来验「暂停后删」；其余立即下完
        val engine = FakeEngine { request, _ ->
            if (request.url == "u3") kotlinx.coroutines.awaitCancellation()
            DownloadOutcome(10, 10)
        }
        val manager = DownloadManager(store, engine, fs, scope = this)

        val ids = manager.enqueueDownloads(
            "课", "活动", 1,
            listOf(DownloadItem("instructor", "u1"), DownloadItem("encoder", "u2")),
        )
        advanceUntilIdle()

        // 取消：删文件 + 删记录（删的是**被取消那条**的文件，不是剩下那条）
        val cancelledPath = store.getAll().first { it.id == ids[0] }.filePath
        manager.cancelDownload(ids[0])
        advanceUntilIdle()
        assertEquals(1, store.rows.size)
        assertEquals(cancelledPath, fs.deleted.single())

        // 已完成 + deleteFile = false：只删记录
        fs.deleted.clear()
        manager.deleteTask(ids[1], deleteFile = false)
        advanceUntilIdle()
        assertTrue(store.rows.isEmpty())
        assertTrue(fs.deleted.isEmpty(), "deleteFile = false 时不该碰文件")

        val id3 = manager.enqueueDownloads("课", "活动", 1, listOf(DownloadItem("instructor", "u3"))).single()
        runCurrent()
        manager.pauseDownload(id3)
        advanceUntilIdle()
        manager.deleteTask(id3, deleteFile = false)
        advanceUntilIdle()
        assertEquals(1, fs.deleted.size)
        assertTrue(store.rows.isEmpty())
    }

    @Test
    fun `启动自愈：上次还在 downloading 的任务被置成 paused`() = runTest {
        val store = FakeStore()
        val id = store.insert(
            DownloadTask(
                activityId = 1,
                courseName = "课",
                activityTitle = "上次没下完",
                cameraType = "instructor",
                videoUrl = "u",
                audioSource = "instructor",
                filePath = "/fake/x.mp4",
                fileSize = -1,
                downloadedSize = 12,
                status = DownloadStatus.DOWNLOADING,
                createTime = 1L,
            ),
        )

        DownloadManager(store, FakeEngine { _, _ -> DownloadOutcome(0, 0) }, FakeFileSystem(), scope = this)
        advanceUntilIdle()

        val row = store.rows.single { it.id == id }
        assertEquals(DownloadStatus.PAUSED, row.status)
        assertEquals(12L, row.downloadedSize, "只是把状态改成暂停，进度不丢（下次带 Range 续传）")
    }

    @Test
    fun `统计与删除已完成：计数口径与搬迁前那三条 COUNT 一致`() = runTest {
        val store = FakeStore()
        var n = 0
        val engine = FakeEngine { _, onProgress ->
            n++
            if (n == 1) throw IllegalStateException("这条要失败")
            onProgress(0, 5)
            DownloadOutcome(5, 5)
        }
        val manager = DownloadManager(store, engine, FakeFileSystem(), scope = this)

        manager.enqueueDownloads(
            "课", "活动", 1,
            listOf(DownloadItem("instructor", "u1"), DownloadItem("encoder", "u2")),
        )
        advanceUntilIdle()

        val stats = manager.getDownloadStats()
        assertEquals(0, stats.downloadingCount)
        assertEquals(1, stats.completedCount)
        assertEquals(0, stats.activeCount, "活跃 = downloading/paused/pending，失败的不算")

        manager.deleteCompleted()
        advanceUntilIdle()
        assertEquals(1, store.rows.size, "只删了已完成那条")
        assertEquals(DownloadStatus.FAILED, store.rows.single().status, "只删了已完成那条")
    }
    @Test
    fun `同一个视频再排一次：复用原来那一行，换上新地址，不新建任务`() = runTest {
        val store = FakeStore()
        var fail = true
        val engine = FakeEngine { _, _ ->
            if (fail) { fail = false; throw IllegalStateException("签名过期") }
            DownloadOutcome(10, 10)
        }
        val manager = DownloadManager(store, engine, FakeFileSystem(), scope = this)

        val first = manager.enqueueDownloads("课", "第 1 讲", 1, listOf(DownloadItem("encoder", "http://v/a.mp4?sign=old"))).single()
        advanceUntilIdle()
        assertEquals(DownloadStatus.FAILED, store.rows.single().status)

        val second = manager.enqueueDownloads("课", "第 1 讲", 1, listOf(DownloadItem("encoder", "http://v/a.mp4?sign=new"))).single()
        advanceUntilIdle()

        assertEquals(first, second, "同一个视频只有一行")
        val row = store.rows.single()
        assertEquals("http://v/a.mp4?sign=new", row.videoUrl, "换上新签名的地址")
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals(engine.requests.map { it.filePath }.distinct().size, 1, "前后两次写的是同一个文件")
    }

    @Test
    fun `同一批连排两次：只有一组任务，下完的不重下`() = runTest {
        val store = FakeStore()
        val fs = FakeFileSystem()
        val engine = FakeEngine { request, _ ->
            fs.sizes[request.filePath] = 10
            DownloadOutcome(10, 10)
        }
        val manager = DownloadManager(store, engine, fs, scope = this)
        val videos = listOf(DownloadItem("instructor", "http://v/a.mp4?s=1"), DownloadItem("encoder", "http://v/b.mp4?s=1"))

        val a = manager.enqueueDownloads("课", "活动", 1, videos)
        val b = manager.enqueueDownloads("课", "活动", 1, videos)
        advanceUntilIdle()
        val c = manager.enqueueDownloads("课", "活动", 1, videos)
        advanceUntilIdle()

        assertEquals(a, b)
        assertEquals(a, c)
        assertEquals(2, store.rows.size)
        assertEquals(2, engine.requests.size, "每个视频只下了一次")
    }

    @Test
    fun `暂停后马上恢复：新的一发等旧的退出后才开始写，同一时刻只有一个写入者`() = runTest {
        val store = FakeStore()
        var writers = 0
        var maxWriters = 0
        val engine = FakeEngine { _, onProgress ->
            writers++
            maxWriters = maxOf(maxWriters, writers)
            try {
                onProgress(0, 100)
                kotlinx.coroutines.delay(1_000)
                DownloadOutcome(100, 100)
            } finally {
                // 模拟写入协程收尾要一点时间
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { kotlinx.coroutines.delay(50) }
                writers--
            }
        }
        val manager = DownloadManager(store, engine, FakeFileSystem(), scope = this)
        val id = manager.enqueueDownloads("课", "活动", 1, listOf(DownloadItem("instructor", "u"))).single()
        runCurrent()

        manager.pauseDownload(id)
        manager.resumeDownload(id)
        manager.resumeDownload(id)
        advanceUntilIdle()

        assertEquals(1, maxWriters, "同一个文件最多一个写入者")
        assertEquals(DownloadStatus.COMPLETED, store.rows.single().status)
    }

    @Test
    fun `删旧条目不连带删掉别的任务还在用的文件`() = runTest {
        val store = FakeStore()
        val fs = FakeFileSystem()
        // 旧版本留下的两行指着同一个文件
        fun row(status: String, t: Long) = DownloadTask(
            activityId = 1, courseName = "课", activityTitle = "活动", cameraType = "encoder", videoUrl = "http://v/a.mp4?s=$t",
            audioSource = "encoder", filePath = "/fake/ClassReplay/课/活动_电脑屏幕.mp4", fileSize = 10, downloadedSize = 10,
            status = status, createTime = t,
        )
        val old = store.insert(row(DownloadStatus.FAILED, 1))
        store.insert(row(DownloadStatus.COMPLETED, 2))
        fs.sizes["/fake/ClassReplay/课/活动_电脑屏幕.mp4"] = 10
        val manager = DownloadManager(store, FakeEngine { _, _ -> DownloadOutcome(0, 0) }, fs, scope = this)
        advanceUntilIdle()

        manager.deleteTask(old, deleteFile = true)
        advanceUntilIdle()

        assertTrue(fs.deleted.isEmpty(), "还有一行用着这个文件，不能删")
        assertEquals(1, store.rows.size)
    }

    @Test
    fun `启动时记录说下完了、本机却没有文件：改成失败，可以重新下载`() = runTest {
        val store = FakeStore()
        store.insert(
            DownloadTask(
                activityId = 1, courseName = "课", activityTitle = "换机导入", cameraType = "encoder", videoUrl = "http://v/a.mp4",
                audioSource = "encoder", filePath = "/fake/ClassReplay/课/x.mp4", fileSize = 10, downloadedSize = 10,
                status = DownloadStatus.COMPLETED, createTime = 1L,
            ),
        )
        DownloadManager(store, FakeEngine { _, _ -> DownloadOutcome(0, 0) }, FakeFileSystem(), scope = this)
        advanceUntilIdle()

        val row = store.rows.single()
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals(MISSING_FILE, row.errorMessage)
    }
}
/** 内存存储：语义照 [DownloadTaskStore] 的 KDoc。 */
private class FakeStore : DownloadTaskStore {

    val rows = mutableListOf<DownloadTask>()
    private var lastId = 0L

    override suspend fun insert(task: DownloadTask): Long {
        val id = ++lastId
        rows.add(task.copy(id = id))
        return id
    }

    override suspend fun getAll(): List<DownloadTask> = rows.sortedByDescending { it.createTime }

    override suspend fun getActiveTasks(): List<DownloadTask> = rows.filter { it.isActive }.sortedByDescending { it.createTime }

    override suspend fun getCompletedTasks(): List<DownloadTask> =
        rows.filter { it.status == DownloadStatus.COMPLETED }.sortedByDescending { it.createTime }

    override suspend fun getDownloadingCount(): Int = rows.count { it.status == DownloadStatus.DOWNLOADING }

    override suspend fun getCompletedCount(): Int = rows.count { it.status == DownloadStatus.COMPLETED }

    override suspend fun getActiveCount(): Int = rows.count { it.isActive }

    override suspend fun getByStatus(status: String): List<DownloadTask> =
        rows.filter { it.status == status }.sortedByDescending { it.createTime }

    override suspend fun deleteById(id: Long) {
        rows.removeAll { it.id == id }
    }

    override suspend fun deleteCompleted() {
        rows.removeAll { it.status == DownloadStatus.COMPLETED }
    }

    override suspend fun updateStatus(id: Long, status: String, errorMessage: String?) {
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) rows[index] = rows[index].copy(status = status, errorMessage = errorMessage)
    }

    override suspend fun updateProgress(id: Long, downloadedSize: Long, fileSize: Long) {
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) rows[index] = rows[index].copy(downloadedSize = downloadedSize, fileSize = fileSize)
    }

    override suspend fun updateSpeed(id: Long, speed: Long) {
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) rows[index] = rows[index].copy(downloadSpeed = speed)
    }

    override suspend fun requeue(id: Long, videoUrl: String) {
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0) rows[index] = rows[index].copy(
            videoUrl = videoUrl, status = DownloadStatus.PENDING, errorMessage = null, downloadSpeed = 0, completeTime = null,
        )
    }
}

/** 内存落盘：只记录调用（真落盘由 `:data` / `:desktop` 两侧的测试验）。 */
private class FakeFileSystem : DownloadFileSystem {

    override val downloadRoot: String = "/fake/ClassReplay"

    val directories = mutableListOf<String>()
    val sizes = mutableMapOf<String, Long>()
    val deleted = mutableListOf<String>()

    override suspend fun ensureDirectory(path: String): Boolean {
        directories.add(path)
        return true
    }

    override suspend fun fileSize(path: String): Long = sizes[path] ?: 0L

    override suspend fun deleteFile(path: String): Boolean {
        deleted.add(path)
        sizes.remove(path)
        return true
    }
}

/** 假执行器：[behavior] 决定这一发怎么结束（正常完成 / 抛异常 / 挂起等取消）。 */
private class FakeEngine(
    private val behavior: suspend (DownloadRequest, suspend (Long, Long) -> Unit) -> DownloadOutcome,
) : DownloadEngine {

    val requests = mutableListOf<DownloadRequest>()
    val discarded = mutableListOf<String>()

    override suspend fun discardPartial(filePath: String) {
        discarded.add(filePath)
    }

    override suspend fun download(
        request: DownloadRequest,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): DownloadOutcome {
        requests.add(request)
        return behavior(request, onProgress)
    }
}
