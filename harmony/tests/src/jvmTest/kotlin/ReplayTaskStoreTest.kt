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
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.ReplayDatabase
import com.xjtu.toolbox.platform.ReplayRow
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.keyValueStore
import java.sql.DriverManager
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.sqlite.SQLiteConfig
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Run the real storage adapter against SQLite. Only the native handle and cursor are substituted.
internal class SqliteReplay(path: String = ":memory:") : ReplayDatabase, AutoCloseable {
    private val connection = DriverManager.getConnection("jdbc:sqlite:$path", SQLiteConfig().apply {
        setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE)
        setBusyTimeout(5000)
    }.toProperties())
    var failCommit = false
    var writes = 0
    val queries = mutableListOf<String>()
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
        queries += sql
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

    @Test fun guardedDeleteUsesTheCurrentRowAndRollsBackOnCommitFailure() = runBlocking {
        SqliteReplay().use { db ->
            val tasks = store(db)
            val id = tasks.insert(task)
            tasks.updateStatus(id, DownloadStatus.DOWNLOADING, null)
            db.queries.clear()
            assertTrue(tasks.isDownloading(id))
            assertFalse(tasks.deleteUnlessDownloading(id))
            assertTrue(db.queries.all { "WHERE id=$id" in it })
            assertEquals(DownloadStatus.DOWNLOADING, tasks.getById(id)?.status)
            tasks.updateStatus(id, DownloadStatus.PAUSED, null)
            db.failCommit = true
            assertFailsWith<IllegalStateException> { tasks.deleteUnlessDownloading(id) }
            db.failCommit = false
            assertNotNull(tasks.getById(id))
            assertTrue(tasks.deleteUnlessDownloading(id))
            assertNull(tasks.getById(id))
            assertFalse(tasks.isDownloading(id))
        }
    }

    @Test fun separateReaderAllocatesWithoutReadingUncommittedInserts() = runBlocking {
        SqliteReplay().use { db ->
            val adapter = object : ReplayDatabase by db {
                override val readsOwnWrites = false
            }
            val queue = store(adapter)
            val first = queue.insert(task)
            assertEquals(1L, first)
            queue.deleteById(first)
            db.failCommit = true
            assertFails { queue.insert(task) }
            db.failCommit = false
            val next = store(adapter).insert(task)
            assertEquals(2L, next)
            assertEquals(next, queue.getAll().single().id)
            assertFalse(db.queries.any { it.startsWith("SELECT MAX(id)") })
        }
    }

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
    @Test fun targetedEditsMatchDocumentEditsWithoutReadingUnrelatedPayloads() {
        val old = keyValueStore("row-edit-${System.nanoTime()}")
        val raw = """{"messages":[{"id":"a'🍎","n":1},{"id":"b","n":2},{"id":"a'🍎","n":3}],"readAt":{"a/b":1},"future":{"opaque":[1,2]}}"""
        try {
            old.putString("data", raw)
            SqliteReplay().use { db ->
                val store = RowDocuments(db, old) { CollectionRows.Format.JSON }
                assertEquals(raw, store.getString("data"))
                db.queries.clear()
                val messages = listOf("messages")
                val id = CollectionRows.id("a'🍎")
                store.editRows("data") {
                    assertEquals(2, find(messages, id).size)
                    update(messages, id) { Json.parseToJsonElement(it.toString().replace(""""n":1""", """"n":4""")) }
                    put(listOf("readAt", "a/b"), JsonPrimitive(8))
                }
                assertTrue(db.queries.none { "SELECT p,v" in it || "future" in it || "id:" in it && "🍎" !in it })
                val expected = raw.replace(""""n":1""", """"n":4""").replace(""""a/b":1""", """"a/b":8""")
                assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(store.getString("data")!!))
                store.editRows("data") {
                    val changed = JsonObject(mapOf("id" to JsonPrimitive("a'🍎"), "n" to JsonPrimitive(9)))
                    upsert(messages, changed)
                    assertEquals(listOf(changed, Json.parseToJsonElement("""{"id":"a'🍎","n":3}""")), find(messages, id))
                    delete(messages, id)
                }
                val remaining = """{"messages":[{"id":"b","n":2}],"readAt":{"a/b":8},"future":{"opaque":[1,2]}}"""
                assertEquals(remaining, store.getString("data"))
            }
        } finally {
            old.clear()
        }
    }

    @Test fun rowBatchAndMigrationRollBackTogether() {
        val old = keyValueStore("row-batch-${System.nanoTime()}")
        val raw = """{"values":["a","b"]}"""
        try {
            old.putString("data", raw)
            SqliteReplay().use { db ->
                val store = RowDocuments(db, old) { CollectionRows.Format.JSON }
                db.failCommit = true
                assertFails {
                    store.editRows("data") {
                        delete(listOf("values"), CollectionRows.stringValue("a"))
                        upsert(listOf("values"), JsonPrimitive("c"))
                    }
                }
                db.failCommit = false
                assertEquals(raw, store.getString("data"))
                assertFails {
                    store.editRows("data") {
                        put(listOf("nested", "new"), JsonPrimitive(1))
                        error("abort")
                    }
                }
                assertEquals(raw, store.getString("data"))
                store.remove("data")
                assertNull(store.editRows("data") { get(listOf("values")) })
                assertNull(store.getString("data"))
                assertEquals(raw, old.getString("data"))
            }
        } finally {
            old.clear()
        }
    }

    @Test fun timedStampRequiresRootAndSupportsTimestampOnlyUpdatesOnExistingDocuments() {
        val old = keyValueStore("row-timed-${System.nanoTime()}")
        try {
            SqliteReplay().use { db ->
                val store = RowDocuments(db, old) { CollectionRows.Format.TIMED }
                assertFails { store.editRows("data") { stamp = 1 } }
                assertFalse(store.contains("data"))
                assertNull(store.getString("data"))
                store.editRows("data") {
                    stamp = 2
                    put(emptyList(), JsonArray(emptyList()))
                }
                assertEquals("2\n[]", store.getString("data"))
                store.editRows("data") { stamp = 3 }
                assertEquals("3\n[]", store.getString("data"))
                store.remove("data")
                assertFails { store.editRows("data") { stamp = 4 } }
                assertFalse(store.contains("data"))
                assertNull(store.getString("data"))
            }
        } finally {
            old.clear()
        }
    }

    @Test fun numericRowEditsMatchListOperationsAcrossReopen() {
        val file = Files.createTempFile("row-differential", ".db")
        val old = keyValueStore("row-differential-${System.nanoTime()}")
        fun item(id: Long, n: Int) = JsonObject(mapOf("id" to JsonPrimitive(id), "n" to JsonPrimitive(n)))
        val expected = mutableListOf(item(3, 0), item(1, 2))
        try {
            old.putString("data", JsonArray(expected).toString())
            repeat(2) { phase ->
                SqliteReplay(file.toString()).use { db ->
                    val store = RowDocuments(db, old) { CollectionRows.Format.JSON }
                    repeat(30) { step ->
                        val id = ((step * 7 + phase) % 11).toLong()
                        val value = item(id, phase * 30 + step)
                        store.editRows("data") {
                            val identity = CollectionRows.id(id)
                            val index = expected.indexOfFirst { it["id"] == JsonPrimitive(id) }
                            assertEquals(expected.getOrNull(index), find(emptyList(), identity).singleOrNull())
                            assertTrue(find(emptyList(), CollectionRows.id(id.toString())).isEmpty())
                            when (step % 3) {
                                0 -> {
                                    upsert(emptyList(), value)
                                    if (index < 0) expected.add(value) else expected[index] = value
                                }
                                1 -> {
                                    update(emptyList(), identity) {
                                        check(index >= 0)
                                        value
                                    }
                                    if (index >= 0) expected[index] = value
                                }
                                else -> {
                                    delete(emptyList(), identity)
                                    if (index >= 0) expected.removeAt(index)
                                }
                            }
                        }
                        assertEquals(JsonArray(expected).toString(), store.getString("data"))
                    }
                }
            }
        } finally {
            Files.deleteIfExists(file)
            old.clear()
        }
    }

    @Test fun concurrentHandlesSerializeReadModifyWriteAndCaughtNestedFailureAborts() {
        val file = Files.createTempFile("row-concurrent", ".db")
        val old = keyValueStore("row-concurrent-${System.nanoTime()}")
        val executor = Executors.newFixedThreadPool(2)
        val path = listOf("count")
        try {
            SqliteReplay(file.toString()).use { db ->
                val store = RowDocuments(db, old) { CollectionRows.Format.JSON }
                store.putString("data", """{"count":0}""")
                val increments = List(2) {
                    Callable {
                        SqliteReplay(file.toString()).use { other ->
                            val worker = RowDocuments(other, old) { CollectionRows.Format.JSON }
                            repeat(20) {
                                worker.editRows("data") {
                                    val before = (get(path) as JsonPrimitive).content.toInt()
                                    put(path, JsonPrimitive(before + 1))
                                }
                            }
                        }
                    }
                }
                executor.invokeAll(increments, 20, TimeUnit.SECONDS).forEach { it.get() }
                assertEquals("""{"count":40}""", store.getString("data"))
                assertFails {
                    store.withFreshSnapshot {
                        runCatching {
                            store.editRows("data") {
                                put(path, JsonPrimitive(41))
                                error("nested failure")
                            }
                        }
                    }
                }
                assertEquals("""{"count":40}""", store.getString("data"))
            }
        } finally {
            executor.shutdownNow()
            Files.deleteIfExists(file)
            old.clear()
        }
    }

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
    @Test fun erasePartitionWipesRdbSanitizationAndCallsLegacyEraseWithoutReload() {
        val base = keyValueStore("row-erase-${System.nanoTime()}")
        var erased = false
        var freshCalls = 0
        val legacy = object : com.xjtu.toolbox.platform.ProcessSnapshotStore, com.xjtu.toolbox.platform.KeyValueStore by base {
            override fun <T> withFreshSnapshot(block: () -> T): T {
                freshCalls++
                if (!erased) error("erasePartition must not decode a potentially corrupt legacy snapshot")
                return block()
            }
            override fun erasePartition() {
                erased = true
                base.erasePartition()
            }
        }
        try {
            SqliteReplay().use { db ->
                val store = RowDocuments(db, legacy) { CollectionRows.Format.TIMED }
                store.putString("lms_activities_1", "10\n[{\"id\":1}]")
                db.execute("INSERT OR REPLACE INTO activity_sanitization(k,version) VALUES('lms_activities_1',1)")
                assertEquals(0, freshCalls)
                store.erasePartition()
                assertTrue(erased)
                assertEquals(0, freshCalls)
                assertEquals(0L, db.query("SELECT COUNT(*) FROM entries") { it.long(0) }.single())
                assertEquals(0L, db.query("SELECT COUNT(*) FROM activity_sanitization") { it.long(0) }.single())
                assertEquals(listOf("-"), db.query("SELECT stamp FROM documents WHERE k='lms_activities_1'") { it.text(0) })
                assertNull(store.getString("lms_activities_1"))
                assertEquals(0, freshCalls)
                assertTrue(store.keys().isEmpty())
            }
        } finally {
            base.clear()
        }
    }

    @Test fun rowEditorLastRowPrependAndAppendBoundedWorkWithoutReadingUnrelatedRows() {
        val old = keyValueStore("row-helpers-${System.nanoTime()}")
        try {
            SqliteReplay().use { db ->
                val store = RowDocuments(db, old) { CollectionRows.Format.JSON }
                store.putString("tickets", """[{"id":"T1","category":"有bug","content":"old","at":1}]""")
                db.queries.clear()
                assertTrue(store.editRows("tickets") {
                    assertEquals(listOf(CollectionRows.id("T1")), rowKeys(emptyList()))
                    prepend(emptyList(), Json.parseToJsonElement("""{"id":"T2","category":"其他","content":"new","at":2}"""))
                })
                assertTrue(db.queries.none { "SELECT p,v" in it || """id:"T1"""" in it })
                assertEquals(
                    """[{"id":"T2","category":"其他","content":"new","at":2},{"id":"T1","category":"有bug","content":"old","at":1}]""",
                    store.getString("tickets"),
                )
                store.putString("obj", """{"a":1}""")
                assertFalse(store.editRows("obj") { prepend(emptyList(), JsonPrimitive(1)) })
                assertNull(store.editRows("obj") { rowKeys(emptyList()) })
                assertNull(store.editRows("obj") { lastRow(emptyList()) })

                store.putString("marks", """[{"at":5,"seat":"expired"},{"at":20,"seat":"first"},{"at":20,"seat":"dup"},{"at":30,"seat":"keep"}]""")
                db.queries.clear()
                val last = store.editRows("marks") { lastRow(emptyList()) }
                assertEquals(Json.parseToJsonElement("""{"at":30,"seat":"keep"}"""), last)
                assertTrue(db.queries.none { "at:5" in it || "at:20" in it })
                db.queries.clear()
                assertTrue(store.editRows("marks") {
                    appendBounded(
                        emptyList(),
                        Json.parseToJsonElement("""{"at":40,"seat":"newest"}"""),
                        shouldExpire = { key, readValue ->
                            val at = if (key.startsWith("at:")) key.removePrefix("at:").trim('"').toLongOrNull()
                            else ((readValue() as? JsonObject)?.get("at") as? JsonPrimitive)?.content?.toLongOrNull()
                            at != null && at <= 10L
                        },
                        limit = 2,
                    )
                })
                assertTrue(db.queries.none { "at:30" in it })
                assertEquals(
                    """[{"at":30,"seat":"keep"},{"at":40,"seat":"newest"}]""",
                    store.getString("marks"),
                )
            }
        } finally {
            old.clear()
        }
    }
}

class CollectionLayoutTest {
    @Test fun onlyApprovedRecordsAreRoutedToRows() {
        val names = listOf(
            "inbox_user1" to "data", "inbox_user_1" to "data", "self_todosdefault" to "data",
            "self_todos_a_b" to "data",
            "lms_duev2_dC1h" to "lms_due_items", "lms_duev2_dC1h" to "lms_due_items_v2",
            "lms_due_user1" to "lms_due_items_v2", "lms_due_a_b" to "lms_due_items_v2",
            "jiaocai1_shelf" to "rows",
            "mobile_schedule_guest" to "custom_courses", "agent_index_a" to "index",
            "calendar_sync_YQ" to "namespace", "mobile_schedule_account_YQ" to "lms_activities_12",
            "library_log_user1" to "cards", "library_log_user_1" to "marks", "library_logdefault" to "marks",
            "feedback" to "tickets", "feedback" to "reply_cache", "feedback_demo" to "public_qa",
            "lms_submit_log_user1" to "records", "lms_submit_log_a_b" to "records",
            "major_history_user1" to "records", "major_history_a_b" to "records",
            "lms_downloads" to "records", "download_history_guest" to "exported_file_history",
            "friend_timetables" to "list_user1",
            "attendance_records_ug_user1" to "2026-2027-1", "attendance_records_ug_a_b" to "2026-2027-1",
            "attendance_records_pgv2_dC1h" to "2026-2027-1",
            "agent_shares_user1" to "materials", "agent_shares_a_b" to "materials", "agent_sharesv2_dC1h" to "materials",
        )
        for ((name, key) in names) assertNotNull(com.xjtu.toolbox.platform.CollectionRows.layout(name)?.invoke(key), "$name/$key")
        for (name in listOf("accounts","app_settings","downloads","agent_memory","speech_input_a","feedback_backup","inboxOther"))
            assertNull(com.xjtu.toolbox.platform.CollectionRows.layout(name), name)
        assertNull(com.xjtu.toolbox.platform.CollectionRows.layout("inbox_settings_cache")?.invoke("other"))
        val schedule = checkNotNull(com.xjtu.toolbox.platform.CollectionRows.layout("mobile_schedule_guest"))
        for (key in listOf("schedule_2026", "exams", "custom_courses_broken")) assertNull(schedule(key))
        assertNull(com.xjtu.toolbox.platform.CollectionRows.layout("friend_timetables")?.invoke("overlay_A"))
        assertNull(com.xjtu.toolbox.platform.CollectionRows.layout("feedback")?.invoke("draft"))
        assertNull(com.xjtu.toolbox.platform.CollectionRows.layout("agent_shares_user1")?.invoke("other"))
    }

    @Test fun alignedCollectionsUseDistinctBusinessRowKeys() {
        val samples = listOf(
            """[{"sbh":"101","courseName":"高数"},{"date":"2026-10-01","startTime":"08:00","courseName":"物理","location":"主楼"}]""",
            """[{"sbh":"","date":"2026-10-01","startTime":"08:00","courseName":"物理","location":"主楼"},{"sbh":"  ","date":"2026-10-01","startTime":"10:00","courseName":"高数","location":"西楼"},{"sbh":null,"date":"2026-10-02","startTime":"08:00","courseName":"化学","location":"北楼"}]""",
            """[{"uri":"content://dl/1"},{"uri":"content://dl/2"}]""",
            """[{"at":10,"profession":"甲"},{"at":20,"profession":"乙"}]""",
            """[{"date":"2026-10-01","area":"二楼","seat":"A1"},{"date":"2026-10-01","area":"二楼","seat":"A2"}]""",
            """[{"q":"谁","a":"我"},{"q":"哪","a":"这"}]""",
            """[{"id":1,"text":"摘录"},{"id":2,"text":"笔记"}]""",
        )
        for (source in samples) {
            val rows = com.xjtu.toolbox.platform.CollectionRows.split(source)
            assertEquals(Json.parseToJsonElement(source).let { (it as JsonArray).size + 1 }, rows.size, source)
            assertFalse(rows.keys.any { it.startsWith("/position:") || it.startsWith("/duplicate:") || it.startsWith("/sbh:\"\"") || it.startsWith("/sbh:\"  \"") || it.startsWith("/sbh:null") }, source)
            assertEquals(source, com.xjtu.toolbox.platform.CollectionRows.join(rows))
        }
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
