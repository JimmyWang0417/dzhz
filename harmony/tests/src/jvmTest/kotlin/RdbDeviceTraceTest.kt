package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.media.*
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.ReplayDatabase
import com.xjtu.toolbox.platform.ReplayRow
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.keyValueStore
import java.io.File
import java.sql.DriverManager
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

/** Capture only synthetic inputs. Reuse the actual Kotlin stores to derive the SQL sent to the device. */
class RdbDeviceTraceTest {
    private var useHandle = true
    private val steps = mutableListOf<JsonObject>()

    private inner class TraceDb(val name: String) : ReplayDatabase, AutoCloseable {
        override val readsOwnWrites = useHandle
        private val path = File.createTempFile("trace", ".db")
        private fun open() = DriverManager.getConnection("jdbc:sqlite:" + path.path)
        private var connection = open()
        private fun openReader() = if (readsOwnWrites) null else open().also {
            it.createStatement().use { stmt -> stmt.execute("PRAGMA journal_mode=WAL") }
        }
        private var reader = openReader()
        private fun record(op: String, sql: String = "", rows: JsonArray = JsonArray(emptyList())) {
            steps += buildJsonObject {
                put("db", "$name.db")
                put("op", op)
                put("sql", sql)
                put("expected", rows)
            }
        }
        override fun begin() { connection.autoCommit = false; record("begin") }
        override fun commit() { connection.autoCommit = true; record("commit") }
        override fun rollback() {
            connection.rollback()
            connection.autoCommit = true
            record("rollback")
        }
        fun reopen() {
            check(connection.autoCommit)
            reader?.close()
            connection.close()
            connection = open()
            reader = openReader()
            record("reopen")
        }
        override fun execute(sql: String) {
            connection.createStatement().use { it.execute(sql) }
            record("exec", sql)
        }
        override fun <T> query(sql: String, read: (ReplayRow) -> T): List<T> {
            val result = mutableListOf<T>()
            val rows = buildJsonArray {
                (reader ?: connection).createStatement().use { stmt ->
                    stmt.executeQuery(sql).use { rs ->
                        while (rs.next()) {
                            add(buildJsonArray {
                                for (i in 1..rs.metaData.columnCount) add(requireNotNull(rs.getString(i)))
                            })
                            result += read(object : ReplayRow {
                                override fun long(column: Int) = rs.getLong(column + 1)
                                override fun text(column: Int): String = rs.getString(column + 1)
                            })
                        }
                    }
                }
            }
            record("query", sql, rows)
            return result
        }
        override fun close() {
            reader?.close()
            connection.close()
            path.delete()
        }
    }

    @Test fun captureNineLayouts() = runBlocking {
        capture("Fixture")
        steps.clear()
        useHandle = false
        capture("Legacy")
    }

    private suspend fun capture(filename: String) {
        val fixtures = listOf(
            Triple("inbox_A", "data", """{"messages":[{"id":"a","text":"甲🍎"}],"todos":[]}"""),
            Triple("self_todos_A", "data", """[{"id":"a","done":false,"title":"甲🍎"}]"""),
            Triple("lms_due_A", "lms_due_items", """[{"courseId":1,"activityId":3,"title":"甲🍎"}]"""),
            Triple("jiaocai1_shelf", "rows", """[{"ssno":123,"title":"甲🍎"}]"""),
            Triple("mobile_schedule_account_A", "custom_courses", """[{"id":1,"courseName":"甲🍎"}]"""),
            Triple("agent_index_A", "index", """[{"id":"a","title":"甲🍎"}]"""),
            Triple("calendar_sync_A", "namespace", "甲🍎"),
            Triple("mobile_schedule_account_A", "lms_activities_2", "123\n" + """[{"id":1,"title":"甲🍎"}]""")
        )
        for ((index, item) in fixtures.withIndex()) {
            val (name, key, raw) = item
            val old = keyValueStore("trace-${System.nanoTime()}")
            try {
                TraceDb("case$index").use { db ->
                    val layout = checkNotNull(CollectionRows.layout(name))
                    old.putStringDurably(key, raw)
                    val store = RowDocuments(db, old, layout)
                    assertEquals(raw, store.getString(key))
                    val changed = raw.replace("甲", "乙'号")
                    assertFailsWith<IllegalStateException> {
                        store.withFreshSnapshot { store.putString(key, changed); error("abort") }
                    }
                    assertEquals(raw, store.getString(key))
                    if (index == 0) {
                        store.editRows(key) {
                            update(listOf("messages"), CollectionRows.id("a")) {
                                Json.parseToJsonElement(it.toString().replace("甲", "乙'号"))
                            }
                        }
                    } else store.putString(key, changed)
                    db.reopen()
                    assertEquals(changed, RowDocuments(db, old, layout).getString(key))
                }
            } finally { old.clear() }
        }
        val task = DownloadTask(0, 42, "甲'🍎", "第一讲", "encoder", "opaque", "teacher",
            "/mine/1.mp4", 500, 100, DownloadStatus.PAUSED, 123)
        val kv = keyValueStore("trace-${System.nanoTime()}")
        try {
            val id = JsonDownloadTaskStore(kv).insert(task)
            val raw = assertNotNull(kv.getString(JsonDownloadTaskStore.KEY_ROWS))
            fun tasks(db: ReplayDatabase, data: String?) =
                ReplayTaskStore(db, { data }, { true }, { true }) { it() }
            TraceDb("first").use { a ->
                TraceDb("second").use { b ->
                    val migrated = tasks(a, raw)
                    assertEquals(100L, migrated.getById(id)?.downloadedSize)
                    migrated.updateProgress(id, 250, 500)
                    assertNull(tasks(b, null).getById(id))
                    a.reopen()
                    val restored = tasks(a, raw)
                    assertEquals(250L, restored.getById(id)?.downloadedSize)
                    restored.deleteById(id)
                    assertEquals(id + 1, restored.insert(task))
                    assertEquals(id + 1, restored.getAll().single().id)
                }
            }
        } finally { kv.clear() }
        val output = File("build/rdb-probe/$filename.json")
        output.parentFile.mkdirs()
        output.writeText(JsonArray(steps).toString())
    }
}
