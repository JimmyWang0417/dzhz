package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.ReplayDatabase
import com.xjtu.toolbox.platform.ReplayRow
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.keyValueStore
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.*

class RowDocumentsSeparateReaderTest {
    private class SplitDatabase(val writer: SqliteReplay, val reader: SqliteReplay) : ReplayDatabase by writer {
        override val readsOwnWrites = false
        override fun <T> query(sql: String, read: (ReplayRow) -> T) = reader.query(sql, read)
    }

    private fun withDatabase(block: (SplitDatabase, KeyValueStore) -> Unit) {
        val file = Files.createTempFile("split-rows", ".db").toFile()
        val legacy = keyValueStore(file.name)
        try {
            SqliteReplay(file.path).use { writer ->
                SqliteReplay(file.path).use { reader -> block(SplitDatabase(writer, reader), legacy) }
            }
        } finally {
            legacy.clear()
            file.delete()
        }
    }

    @Test fun migrationAndEditsAreAtomicAcrossIndependentConnections() = withDatabase { db, legacy ->
        val key = "d'a🍎"
        val raw = """{"x":1,"future":{"n":2}}"""
        legacy.putStringDurably(key, raw)
        val store = RowDocuments(db, legacy) { CollectionRows.Format.JSON }
        db.writer.failCommit = true
        assertFailsWith<IllegalStateException> {
            store.withFreshSnapshot {
                assertEquals(raw, store.getString(key))
                store.editRows(key) { put(listOf("x"), JsonPrimitive(7)) }
                assertEquals(0L, db.query("SELECT COUNT(*) FROM documents") { it.long(0) }.single())
            }
        }
        db.writer.failCommit = false
        assertEquals(raw, legacy.getString(key))
        assertEquals(0L, db.query("SELECT COUNT(*) FROM entries") { it.long(0) }.single())
        assertEquals(raw, store.getString(key))
        db.reader.queries.clear()
        store.editRows(key) {
            val path = listOf("x")
            put(path, null)
            assertNull(get(path))
            put(path, JsonPrimitive(9))
            assertEquals(JsonPrimitive(9), get(path))
        }
        assertFalse(db.reader.queries.any { "SELECT p,v" in it || "future" in it })
        val reopened = RowDocuments(db, legacy) { CollectionRows.Format.JSON }
        assertEquals(Json.parseToJsonElement("""{"x":9,"future":{"n":2}}"""),
            Json.parseToJsonElement(assertNotNull(reopened.getString(key))))
        reopened.remove(key)
        assertNull(store.getString(key))
        assertEquals(raw, legacy.getString(key))
    }

    @Test fun nestedWritesAndClearMaskCommittedRowsAndDiscardFailedChanges() = withDatabase { db, legacy ->
        val store = RowDocuments(db, legacy) { CollectionRows.Format.STRING }
        store.putString("old", "stored")
        store.withFreshSnapshot {
            store.putString("new", "first")
            assertEquals(setOf("new", "old"), store.keys())
            store.clear()
            assertTrue(store.keys().isEmpty())
            assertNull(store.getString("old"))
            assertFalse(store.contains("new"))
            store.putString("new", "second")
            assertEquals("second", store.getString("new"))
            assertEquals(setOf("new"), store.keys())
        }
        assertFailsWith<IllegalStateException> {
            store.withFreshSnapshot {
                store.putString("new", "failed")
                runCatching { store.withFreshSnapshot { error("abort inner transaction") } }
                Unit
            }
        }
        assertEquals("second", store.getString("new"))
        assertNull(store.getString("old"))
    }

    @Test fun newActivityRootAndEditedMediaAreCheckedBeforeCommit() = withDatabase { db, legacy ->
        val store = RowDocuments(db, legacy) { CollectionRows.Format.TIMED }
        val key = "lms_activities_2"
        assertFailsWith<IllegalArgumentException> { store.editRows(key) { stamp = 1 } }
        val unsafe = """[{"id":1,"title":"ok","replayDownloadUrls":["https://example.invalid/video"]}]"""
        store.withFreshSnapshot {
            store.editRows(key) {
                stamp = 2
                put(emptyList(), Json.parseToJsonElement(unsafe))
            }
            assertEquals("2\n" + """[{"id":1,"title":"ok"}]""", store.getString(key))
            store.editRows(key) { stamp = 3 }
        }
        assertEquals("3\n" + """[{"id":1,"title":"ok"}]""", store.getString(key))
        assertFalse(db.query("SELECT v FROM entries") { it.text(0) }.any { "example.invalid" in it })
    }

    @Test fun failedWriteCannotPublishMigrationAndNativeReaderStillChecksPersistedRows() = withDatabase { db, legacy ->
        legacy.putStringDurably("data", "source")
        val failure = object : ReplayDatabase by db {
            override fun execute(sql: String) {
                if (sql.startsWith("INSERT OR REPLACE INTO documents")) error("simulated write failure")
                db.execute(sql)
            }
        }
        assertFails { RowDocuments(failure, legacy) { CollectionRows.Format.STRING }.getString("data") }
        assertEquals(0L, db.query("SELECT COUNT(*) FROM entries") { it.long(0) }.single())
        val native = object : ReplayDatabase by db.writer {
            override fun execute(sql: String) {
                // A silently missing payload must fail native read-back before committing a marker.
                if (!sql.contains("INTO entries(")) db.writer.execute(sql)
            }
        }
        assertFails { RowDocuments(native, legacy) { CollectionRows.Format.STRING }.getString("data") }
        assertEquals(0L, db.query("SELECT COUNT(*) FROM documents") { it.long(0) }.single())
        assertEquals("source", RowDocuments(db, legacy) { CollectionRows.Format.STRING }.getString("data"))
    }
}
