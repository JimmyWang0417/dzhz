package com.xjtu.toolbox.media

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put

/**
 * 下载任务表的 JSON 落盘版（桌面与 serve 共用；Android 用 Room）。
 *
 * 一个键 [KEY_ROWS] 存整张表的 JSON 数组，字段名与 [DownloadTask] 的属性同名；进程内留一份快照，
 * 每次写整份落盘。读的时候逐行解：坏一行只丢那一行，不会整表读空、下次写盘再把空表写回去。
 * 两端各用自己的店名（桌面 `download_tasks`、serve `serve_download_tasks`），互不读写对方的文件。
 */
class JsonDownloadTaskStore(private val store: KeyValueStore) : DownloadTaskStore {

    private val lock = Mutex()

    /** 进程内的当前快照（构造时读一次；每次写都整份落盘）。 */
    private val rows: MutableList<DownloadTask> = read().toMutableList()

    private var lastId: Long = rows.maxOfOrNull { it.id } ?: 0L

    override suspend fun insert(task: DownloadTask): Long = lock.withLock {
        val id = ++lastId
        rows.add(task.copy(id = id))
        persist()
        id
    }

    override suspend fun getAll(): List<DownloadTask> = lock.withLock { rows.byCreateTimeDesc() }

    override suspend fun getById(id: Long): DownloadTask? = lock.withLock {
        // 与按创建时间稳定降序后取首条一致，包括旧表中的重复编号和同时间记录。
        var newest: DownloadTask? = null
        for (task in rows) {
            if (task.id == id && (newest == null || task.createTime > newest.createTime)) newest = task
        }
        newest
    }

    private fun hasDownloadLocked(id: Long) = rows.any { it.id == id && it.status == DownloadStatus.DOWNLOADING }

    override suspend fun isDownloading(id: Long): Boolean = lock.withLock { hasDownloadLocked(id) }

    override suspend fun existsByFilePath(path: String): Boolean = lock.withLock { rows.any { it.filePath == path } }

    override suspend fun getActiveTasks(): List<DownloadTask> = lock.withLock {
        rows.filter { it.isActive }.byCreateTimeDesc()
    }

    override suspend fun getCompletedTasks(): List<DownloadTask> = lock.withLock {
        rows.filter { it.status == DownloadStatus.COMPLETED }.byCreateTimeDesc()
    }

    override suspend fun getDownloadingCount(): Int = lock.withLock {
        rows.count { it.status == DownloadStatus.DOWNLOADING }
    }

    override suspend fun getCompletedCount(): Int = lock.withLock {
        rows.count { it.status == DownloadStatus.COMPLETED }
    }

    override suspend fun getActiveCount(): Int = lock.withLock { rows.count { it.isActive } }

    override suspend fun getByStatus(status: String): List<DownloadTask> = lock.withLock {
        rows.filter { it.status == status }.byCreateTimeDesc()
    }

    override suspend fun deleteById(id: Long) {
        mutate { it.removeAll { row -> row.id == id } }
    }

    override suspend fun deleteUnlessDownloading(id: Long): Boolean = lock.withLock {
        if (hasDownloadLocked(id)) return@withLock false
        rows.removeAll { it.id == id }.also { if (it) persist() }
    }

    override suspend fun deleteCompleted() {
        mutate { it.removeAll { row -> row.status == DownloadStatus.COMPLETED } }
    }

    override suspend fun updateStatus(id: Long, status: String, errorMessage: String?) {
        // 与 Room 那条窄 UPDATE 同一条语义：status 与 errorMessage 一起写（默认 null = 清掉上次的失败原因）
        mutate { rows ->
            val index = rows.indexOfFirst { it.id == id }
            if (index >= 0) rows[index] = rows[index].copy(status = status, errorMessage = errorMessage)
        }
    }

    override suspend fun updateProgress(id: Long, downloadedSize: Long, fileSize: Long) {
        mutate { rows ->
            val index = rows.indexOfFirst { it.id == id }
            if (index >= 0) rows[index] = rows[index].copy(downloadedSize = downloadedSize, fileSize = fileSize)
        }
    }

    override suspend fun updateSpeed(id: Long, speed: Long) {
        mutate { rows ->
            val index = rows.indexOfFirst { it.id == id }
            if (index >= 0) rows[index] = rows[index].copy(downloadSpeed = speed)
        }
    }

    override suspend fun requeue(id: Long, videoUrl: String) {
        mutate { rows ->
            val index = rows.indexOfFirst { it.id == id }
            if (index >= 0) rows[index] = rows[index].requeued(videoUrl)
        }
    }

    private suspend fun mutate(block: (MutableList<DownloadTask>) -> Unit) = lock.withLock {
        block(rows)
        persist()
    }

    private fun persist() {
        // 写盘失败（文件被占用等）不往外抛：内存快照照常更新，下次写盘再整份落一次；
        // 抛出去会让下载进度更新把任务判失败、insert 拿不到 id 却在内存里留一行
        runCatching { store.putString(KEY_ROWS, encode(rows)) }
    }

    private fun read(): List<DownloadTask> {
        val raw = store.getString(KEY_ROWS) ?: return emptyList()
        val array = runCatching { AppJson.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val filePath = o.text("filePath")
            if (filePath.isEmpty()) return@mapNotNull null
            DownloadTask(
                id = o.text("id").toLongOrNull() ?: 0L,
                activityId = o.text("activityId").toIntOrNull() ?: 0,
                courseName = o.text("courseName"),
                activityTitle = o.text("activityTitle"),
                cameraType = o.text("cameraType"),
                videoUrl = o.text("videoUrl"),
                audioSource = o.text("audioSource"),
                filePath = filePath,
                fileSize = o.text("fileSize").toLongOrNull() ?: -1L,
                downloadedSize = o.text("downloadedSize").toLongOrNull() ?: 0L,
                status = o.text("status").ifBlank { DownloadStatus.PENDING },
                createTime = o.text("createTime").toLongOrNull() ?: 0L,
                completeTime = o.nullableText("completeTime")?.toLongOrNull(),
                errorMessage = o.nullableText("errorMessage"),
                downloadSpeed = o.text("downloadSpeed").toLongOrNull() ?: 0L,
            )
        }
    }

    private fun encode(items: List<DownloadTask>): String = buildJsonArray {
        items.forEach { row ->
            add(
                buildJsonObject {
                    put("id", row.id)
                    put("activityId", row.activityId)
                    put("courseName", row.courseName)
                    put("activityTitle", row.activityTitle)
                    put("cameraType", row.cameraType)
                    put("videoUrl", row.videoUrl)
                    put("audioSource", row.audioSource)
                    put("filePath", row.filePath)
                    put("fileSize", row.fileSize)
                    put("downloadedSize", row.downloadedSize)
                    put("status", row.status)
                    put("createTime", row.createTime)
                    put("completeTime", row.completeTime?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("errorMessage", row.errorMessage?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("downloadSpeed", row.downloadSpeed)
                },
            )
        }
    }.toString()

    /** 缺字段 / JSON null 都当空串。 */
    private fun JsonObject.text(key: String): String {
        val v = this[key] ?: return ""
        if (v is JsonNull) return ""
        return (v as? JsonPrimitive)?.content.orEmpty()
    }

    /** 同 [text]，但字段本来就没有时返回 null（`completeTime` / `errorMessage` 是可空列）。 */
    private fun JsonObject.nullableText(key: String): String? {
        val v = this[key] ?: return null
        if (v is JsonNull) return null
        return (v as? JsonPrimitive)?.content
    }

    companion object {
        /** 整张表存在这一个键下。 */
        const val KEY_ROWS = "rows"
    }
}

/** 与 Android 那条 SQL 的 `ORDER BY createTime DESC` 一致。 */
private fun List<DownloadTask>.byCreateTimeDesc(): List<DownloadTask> = sortedByDescending { it.createTime }

/** [DownloadTaskStore.requeue] 的语义：换地址、回到等待，失败原因 / 速度 / 完成时间清掉，路径和已下字节不动。 */
internal fun DownloadTask.requeued(videoUrl: String) = copy(
    videoUrl = videoUrl, status = DownloadStatus.PENDING, errorMessage = null, downloadSpeed = 0, completeTime = null,
)
