package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.media.DownloadProgress
import com.xjtu.toolbox.media.DownloadStatus
import com.xjtu.toolbox.media.DownloadTask
import com.xjtu.toolbox.media.DownloadTaskStore
import com.xjtu.toolbox.media.requeued
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.ensureActive
import com.xjtu.toolbox.platform.ReplayDatabase
import com.xjtu.toolbox.platform.ReplayRow
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

// One database per account. Only the two counters change on periodic progress writes.
// Preserve the remaining model as a single record so new optional fields survive upgrades.
internal class ReplayTaskStore(
    private val db: ReplayDatabase,
    private val legacy: () -> String?,
    private val owns: (DownloadTask) -> Boolean,
    private val current: () -> Boolean,
    private val commitGuard: (() -> Unit) -> Unit,
) : DownloadTaskStore {
    private var ready = false
    private val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun checkOwner() {
        if (!current()) throw CancellationException("账号已切换")
    }

    private fun <T> transaction(checkActive: () -> Unit, work: () -> T): T {
        db.begin()
        try {
            val result = work()
            commitGuard {
                checkActive()
                checkOwner()
                db.commit()
            }
            return result
        } catch (failure: Throwable) {
            try { db.rollback() } catch (rollback: Exception) { failure.addSuppressed(rollback) }
            throw failure
        }
    }

    private suspend fun <T> access(write: Boolean = false, work: () -> T): T = withContext(Dispatchers.IO) {
        synchronizedBlock(db) {
            checkOwner()
            if (!ready) {
                val schema = "CREATE TABLE IF NOT EXISTS replay_meta(version INTEGER PRIMARY KEY)"
                if (!db.readsOwnWrites) db.execute(schema)
                transaction({ ensureActive() }) {
                    if (db.readsOwnWrites) db.execute(schema)
                    val version = db.query("SELECT version FROM replay_meta") { it.long(0) }
                    if (version.isEmpty()) {
                        db.execute("CREATE TABLE tasks(id INTEGER PRIMARY KEY AUTOINCREMENT, status TEXT NOT NULL, created INTEGER NOT NULL, payload TEXT NOT NULL, downloaded INTEGER NOT NULL, total INTEGER NOT NULL)")
                        db.execute("CREATE INDEX tasks_status ON tasks(status,created)")
                        legacy()?.let { raw ->
                            codec.decodeFromString<List<DownloadTask>>(raw).forEach {
                                ensureActive()
                                require(it.id > 0)
                                add(it, it.id.toString())
                            }
                        }
                        db.execute("INSERT INTO replay_meta VALUES(1)")
                    } else check(version == listOf(1L))
                }
                ready = true
            }
            val result = if (write) transaction({ ensureActive() }, work) else work()
            checkOwner()
            result
        }
    }

    private fun literal(value: String): String {
        require('\u0000' !in value)
        return "'" + value.replace("'", "''") + "'"
    }

    private fun payload(task: DownloadTask): String {
        require(owns(task))
        return literal(codec.encodeToString(task.copy(downloadSpeed = 0)))
    }

    private fun add(task: DownloadTask, id: String) {
        db.execute("INSERT INTO tasks(id,status,created,payload,downloaded,total) VALUES($id,${literal(task.status)},${task.createTime},${payload(task)},${task.downloadedSize},${task.fileSize})")
    }

    private fun rows(where: String) =
        db.query("SELECT id,payload,downloaded,total FROM tasks $where ORDER BY created DESC,id DESC") { row ->
            codec.decodeFromString<DownloadTask>(row.text(1)).copy(
                id = row.long(0), downloadedSize = row.long(2), fileSize = row.long(3),
            ).also { check(owns(it)) }
        }

    private fun byId(id: Long) = rows("WHERE id=$id").singleOrNull()
    private fun status(value: String) = "WHERE status=" + literal(value)
    private val active = listOf(DownloadStatus.DOWNLOADING, DownloadStatus.PAUSED, DownloadStatus.PENDING)
        .joinToString(prefix = "WHERE status IN (", postfix = ")", transform = ::literal)
    private suspend fun count(where: String) = access {
        db.query("SELECT COUNT(*) FROM tasks $where") { it.long(0).toInt() }.single()
    }

    override suspend fun insert(task: DownloadTask) = access(true) {
        if (db.readsOwnWrites) {
            add(task, "NULL")
            db.query("SELECT MAX(id) FROM tasks") { it.long(0) }.single()
        } else {
            // The exclusive writer lock spans allocation and insertion. Keep AUTOINCREMENT's
            // high-water mark even after deleting the highest row or clearing the queue.
            val last = db.query("SELECT COALESCE(MAX(seq),0) FROM sqlite_sequence WHERE name='tasks'") {
                it.long(0)
            }.single()
            check(last in 0 until Long.MAX_VALUE)
            (last + 1).also { add(task, it.toString()) }
        }
    }
    override suspend fun getAll() = access { rows("") }
    override suspend fun getById(id: Long) = access { byId(id) }
    private fun downloading(id: Long) = db.query(
        "SELECT status FROM tasks WHERE id=$id"
    ) { it.text(0) }.singleOrNull() == DownloadStatus.DOWNLOADING

    override suspend fun isDownloading(id: Long) = access { downloading(id) }
    override suspend fun deleteUnlessDownloading(id: Long) = access(true) {
        if (downloading(id)) return@access false
        db.execute("DELETE FROM tasks WHERE id=$id")
        true
    }
    override suspend fun getActiveTasks() = access { rows(active) }
    override suspend fun getCompletedTasks() = getByStatus(DownloadStatus.COMPLETED)
    override suspend fun getByStatus(status: String) = access { rows(status(status)) }
    override suspend fun getDownloadingCount() = count(status(DownloadStatus.DOWNLOADING))
    override suspend fun getCompletedCount() = count(status(DownloadStatus.COMPLETED))
    override suspend fun getActiveCount() = count(active)
    override suspend fun deleteById(id: Long) = access(true) { db.execute("DELETE FROM tasks WHERE id=$id") }
    override suspend fun deleteCompleted() = access(true) {
        db.execute("DELETE FROM tasks " + status(DownloadStatus.COMPLETED))
    }
    override suspend fun updateProgress(id: Long, downloadedSize: Long, fileSize: Long) = access(true) {
        db.execute("UPDATE tasks SET downloaded=$downloadedSize,total=$fileSize WHERE id=$id")
    }
    override suspend fun updateSpeed(id: Long, speed: Long) = Unit // transient in DownloadManager
    private suspend fun change(id: Long, edit: (DownloadTask) -> DownloadTask) = access(true) {
        val task = edit(byId(id) ?: return@access)
        db.execute("UPDATE tasks SET status=${literal(task.status)},payload=${payload(task)},downloaded=${task.downloadedSize},total=${task.fileSize} WHERE id=$id")
    }
    override suspend fun saveCheckpoint(id: Long, progress: DownloadProgress?, status: String, error: String?) =
        change(id) { task ->
            task.copy(status = status, errorMessage = error,
                downloadedSize = progress?.downloadedBytes ?: task.downloadedSize,
                fileSize = progress?.totalBytes ?: task.fileSize)
        }
    override suspend fun updateStatus(id: Long, status: String, errorMessage: String?) =
        change(id) { it.copy(status = status, errorMessage = errorMessage) }
    override suspend fun requeue(id: Long, videoUrl: String) = change(id) { it.requeued(videoUrl) }
}
