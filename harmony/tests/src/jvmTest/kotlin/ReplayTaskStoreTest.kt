package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.media.DownloadManager
import com.xjtu.toolbox.media.DownloadEngine
import com.xjtu.toolbox.media.DownloadFileSystem
import com.xjtu.toolbox.media.DownloadProgress
import com.xjtu.toolbox.media.DownloadRequest
import com.xjtu.toolbox.media.DownloadStatus
import kotlinx.coroutines.coroutineScope
import com.xjtu.toolbox.media.DownloadTask
import com.xjtu.toolbox.media.JsonDownloadTaskStore
import com.xjtu.toolbox.platform.keyValueStore
import java.sql.DriverManager
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

// Run the real storage adapter against SQLite. Only the native handle and cursor are substituted.
private class SqliteReplay(path: String = ":memory:") : ReplayDatabase, AutoCloseable {
    private val connection = DriverManager.getConnection("jdbc:sqlite:$path")
    var failCommit = false
    var writes = 0
    override fun begin() { connection.autoCommit = false }
    override fun commit() {
        check(!failCommit)
        connection.commit()
        connection.autoCommit = true
    }
    override fun rollback() { connection.rollback(); connection.autoCommit = true }
    override fun close() = connection.close()
    override fun execute(sql: String) {
        connection.createStatement().use { it.execute(sql) }
        writes++
    }
    override fun <T> query(sql: String, read: (ReplayRow) -> T) = connection.createStatement().use { stmt ->
        stmt.executeQuery(sql).use { rs ->
            val row = object : ReplayRow {
                override fun long(column: Int) = rs.getLong(column + 1)
                override fun text(column: Int): String = rs.getString(column + 1)
            }
            buildList { while (rs.next()) add(read(row)) }
        }
    }
}

class ReplayTaskStoreTest {
    private val task = DownloadTask(0, 42, "课'程 😃", "第一讲", "encoder", "opaque", "teacher",
        "/mine/1.mp4", 500, 100, DownloadStatus.PAUSED, 123, downloadSpeed = 80)
    private fun store(db: ReplayDatabase, legacy: String? = null) =
        ReplayTaskStore(db, { legacy }, { it.filePath.startsWith("/mine/") && it.videoUrl == "opaque" }, { true }) { it() }

    @Test fun migratesActualLegacyFormatOnlyOnce() = runBlocking {
        val file = Files.createTempFile("replay-test", ".db").toFile()
        val kv = keyValueStore(file.name)
        try {
            val old = JsonDownloadTaskStore(kv)
            old.insert(task)
            val id = old.insert(task.copy(createTime = 456, filePath = "/mine/2.mp4"))
            old.deleteById(1)
            val raw = assertNotNull(kv.getString(JsonDownloadTaskStore.KEY_ROWS))
            SqliteReplay(file.path).use { db ->
                val migrated = store(db, raw)
                assertEquals(task.copy(id = id, createTime = 456, filePath = "/mine/2.mp4", downloadSpeed = 0), migrated.getAll().single())
                migrated.deleteById(id)
            }
            SqliteReplay(file.path).use { db ->
                val reopened = store(db, raw)
                assertTrue(reopened.getAll().isEmpty())
                assertTrue(reopened.insert(task) > id)
            }
            assertEquals(raw, kv.getString(JsonDownloadTaskStore.KEY_ROWS))
        } finally { kv.clear(); file.delete() }
    }

    @Test fun migrationRollsBackOnInvalidRowDuplicateOrCommitFailure() = runBlocking {
        SqliteReplay().use { db ->
            val row = task.copy(id = 13)
            for (bad in listOf("[", Json.encodeToString(listOf(row, row)),
                Json.encodeToString(listOf(row, task.copy(id = 14, filePath = "/other/x.mp4"))))) {
                assertFails { store(db, bad).getAll() }
            }
            val source = store(db, Json.encodeToString(listOf(row)))
            db.failCommit = true
            assertFails { source.getAll() }
            db.failCommit = false
            assertEquals(13L, source.getAll().single().id)
        }
    }

    @Test fun switchBeforeCommitRollsBackAndPartitionsAreIndependent() = runBlocking {
        SqliteReplay().use { first -> SqliteReplay().use { second ->
            var current = true
            var switch = false
            val old = ReplayTaskStore(first, { null }, { true }, { current }) {
                if (switch) current = false
                it()
            }
            val id = old.insert(task)
            switch = true
            assertFailsWith<CancellationException> { old.updateProgress(id, 490, 500) }
            assertFailsWith<CancellationException> { old.getAll() }
            assertEquals(100L, store(first).getById(id)?.downloadedSize)
            assertNull(store(second).getById(id))
        } }
    }

    @Test fun reopenRecoversLastCommittedCheckpointAndPausesInterruptedWorker() = runBlocking {
        val file = Files.createTempFile("replay-recover", ".db").toFile()
        try {
            SqliteReplay(file.path).use { db ->
                val queue = store(db)
                val id = queue.insert(task.copy(status = DownloadStatus.DOWNLOADING))
                queue.updateProgress(id, 240, 500)
                db.failCommit = true
                assertFails {
                    queue.saveCheckpoint(id, DownloadProgress(id, 500, 500, 1f, DownloadStatus.COMPLETED),
                        DownloadStatus.COMPLETED, null)
                }
                Unit
            }
            SqliteReplay(file.path).use { db ->
                val queue = store(db)
                val engine = object : DownloadEngine {
                    override suspend fun download(request: DownloadRequest, onProgress: suspend (Long, Long) -> Unit) =
                        error("Recovery must not restart transfers")
                }
                val fs = object : DownloadFileSystem {
                    override val downloadRoot = "/mine"
                    override suspend fun ensureDirectory(path: String) = true
                    override suspend fun fileSize(path: String) = 0L
                    override suspend fun deleteFile(path: String) = false
                }
                coroutineScope {
                    val manager = DownloadManager(queue, engine, fs, this)
                    val row = manager.snapshot().tasks.single()
                    assertEquals(DownloadStatus.PAUSED, row.status)
                    assertEquals(240L, row.downloadedSize)
                    assertEquals(0L, row.downloadSpeed)
                }
                assertEquals(DownloadStatus.PAUSED, queue.getAll().single().status)
            }
        } finally { file.delete() }
    }

    @Test fun onlyTargetRowChangesAndFailedCommitCanRetry() = runBlocking {
        SqliteReplay().use { db ->
            val tasks = store(db, Json.encodeToString((1L..1000L).map { task.copy(id = it) }))
            assertEquals(1000, tasks.getActiveCount())
            val before = db.writes
            repeat(100) { tasks.updateProgress(400, 200L + it, 1000); tasks.updateSpeed(400, 80) }
            assertEquals(100, db.writes - before)
            assertEquals(299L, tasks.getById(400)?.downloadedSize)
            assertEquals(999, tasks.getAll().count { it.downloadedSize == 100L })
            db.failCommit = true
            assertFails { tasks.updateStatus(400, DownloadStatus.COMPLETED) }
            db.failCommit = false
            assertEquals(0, tasks.getCompletedCount())
            tasks.updateStatus(400, DownloadStatus.FAILED, "can't read")
            assertEquals("can't read", tasks.getById(400)?.errorMessage)
            tasks.requeue(400, "opaque")
            assertEquals(299L, tasks.getById(400)?.downloadedSize)
            assertFails { tasks.requeue(400, "https://example.invalid?sign=private") }
            tasks.updateStatus(400, DownloadStatus.COMPLETED)
            assertEquals(1, tasks.getCompletedCount())
            tasks.deleteCompleted()
            assertNull(tasks.getById(400))
        }
    }
}

class CollectionRdbTest {
    @Test fun retainsOrderUnknownFieldsAndDuplicates() {
        val fixture = """{"messages":[{"id":"a","text":"x'y"},{"id":"a","other":1}],"todos":{"x":[]},
            "readAt":{"k/a":2},"untouched":[null,false,1],"future":{}}"""
        val rows = com.xjtu.toolbox.platform.CollectionRows.split(fixture)
        assertTrue(rows.size > 8)
        assertEquals(Json.parseToJsonElement(fixture),
            Json.parseToJsonElement(com.xjtu.toolbox.platform.CollectionRows.join(rows)))
    }

    @Test fun migrateAndChangeOnlyOneRowWithRollbackAndNoResurrection() {
        val legacy = keyValueStore("test-doc-${System.nanoTime()}")
        val old = """[{"id":"a","done":false},{"id":"b"}]"""
        val next = old.replace("false", "true")
        legacy.putString("items", old)
        SqliteReplay().use { db ->
            val store = RowDocuments(db, legacy) { com.xjtu.toolbox.platform.CollectionRows.Format.JSON }
            db.failCommit = true
            assertFails { store.getString("items") }
            assertEquals(old, legacy.getString("items"))
            db.failCommit = false
            assertEquals(old, store.getString("items"))
            val writes = db.writes
            store.putString("items", next)
            assertEquals(1, db.writes - writes)
            db.failCommit = true
            assertFails { store.putString("items", old) }
            db.failCommit = false
            assertEquals(next, store.getString("items"))
            store.remove("items")
            assertNull(RowDocuments(db, legacy) { com.xjtu.toolbox.platform.CollectionRows.Format.JSON }.getString("items"))
        }
        legacy.clear()
    }

    @Test fun twoHandlesReReadAndKeepDifferentAccountsIsolated() {
        val file = Files.createTempFile("docs", ".db").toFile()
        val old = keyValueStore("test-doc-${System.nanoTime()}")
        try {
            SqliteReplay(file.path).use { db ->
                SqliteReplay(file.path).use { worker ->
                    val a = RowDocuments(db, old) { com.xjtu.toolbox.platform.CollectionRows.Format.TIMED }
                    val b = RowDocuments(worker, old) { com.xjtu.toolbox.platform.CollectionRows.Format.TIMED }
                    a.putString("courses", "123\n[1,2]")
                    b.withFreshSnapshot {
                        assertEquals("123\n[1,2]", b.getString("courses"))
                        b.putString("courses", "124\n[1,3]")
                    }
                    assertEquals("124\n[1,3]", a.getString("courses"))
                    SqliteReplay().use { other ->
                        assertNull(RowDocuments(other, old) { com.xjtu.toolbox.platform.CollectionRows.Format.TIMED }.getString("courses"))
                    }
                }
            }
        } finally { file.delete(); old.clear() }
    }
}

class CollectionLayoutTest {
    @Test fun onlyApprovedRecordsAreRoutedToRows() {
        val names = mapOf(
            "inbox_user1" to "data", "self_todosdefault" to "data",
            "lms_duev2_dC1h" to "lms_due_items", "jiaocai1_shelf" to "rows",
            "mobile_schedule_guest" to "custom_courses", "agent_index_a" to "index",
            "calendar_sync_YQ" to "namespace", "mobile_schedule_account_YQ" to "lms_activities_12",
        )
        for ((name, key) in names) assertNotNull(com.xjtu.toolbox.platform.CollectionRows.layout(name)?.invoke(key))
        for (name in listOf("accounts","app_settings","inbox_settings_cache","downloads","agent_memory","speech_input_a"))
            assertNull(com.xjtu.toolbox.platform.CollectionRows.layout(name))
        val schedule = checkNotNull(com.xjtu.toolbox.platform.CollectionRows.layout("mobile_schedule_guest"))
        for (key in listOf("schedule_2026", "exams", "custom_courses_broken")) assertNull(schedule(key))
    }

    @Test fun separateExamAndHomeworkWithSameNumberAndKeepUnicode() {
        val source = """[{"courseId":1,"activityId":3,"title":"甲🍎"},{"courseId":1,"activityId":3,"exam":true,"title":"乙"}]"""
        val rows = com.xjtu.toolbox.platform.CollectionRows.split(source)
        assertEquals(3, rows.size)
        assertEquals(source, com.xjtu.toolbox.platform.CollectionRows.join(rows))
    }

    @Test fun malformedMigrationLeavesSourceAndCanBeRetried() {
        val old = keyValueStore("test-doc-${System.nanoTime()}")
        try {
            SqliteReplay().use { db ->
                val store = RowDocuments(db, old) { com.xjtu.toolbox.platform.CollectionRows.Format.JSON }
                old.putString("items", "[")
                assertFails { store.getString("items") }
                assertEquals("[", old.getString("items"))
                old.putString("items", "[]")
                assertEquals("[]", store.getString("items"))
                store.clear()
                assertNull(store.getString("items"))
            }
        } finally { old.clear() }
    }
}
