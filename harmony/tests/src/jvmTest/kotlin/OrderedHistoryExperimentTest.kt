package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.harmony.OrderedRowsStore.Row
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.ReplayDatabase
import com.xjtu.toolbox.platform.ReplayRow
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import java.nio.file.Files
import kotlin.test.*

/**
 * Experimental ordered collection backed by SQLite in tests only. Rows are unique by [Row.id] and sort by descending [Row.order].
 * Among equal orders, a newly registered row comes before existing ones.
 */
internal interface OrderedRowsStore {
    data class Row(val id: String, val order: Long, val value: String)

    /**
     * Run one durable transaction. For an uninitialized key, call [importLegacy] with the legacy
     * value (if any) and install its unique rows, preserving supplied order among equal ranks.
     * Initialization, edits and the initialized marker commit together or all roll back.
     * An initialized empty collection never falls back to legacy data.
     */
    fun <T> editOrderedRows(
        key: String,
        importLegacy: (String?) -> List<Row>,
        edit: Editor.() -> T,
    ): T

    /**
     * Clear the collection and its legacy value without decoding either. If removal of the
     * legacy value fails after the collection has been cleared, throw and allow cleanup to retry.
     */
    fun clearOrderedRows(key: String)

    interface Editor {
        fun get(id: String): Row?
        fun list(): List<Row>

        /** Replace by ID even when the order value decreases, then keep the newest [limit] rows. */
        fun upsertAndTrim(row: Row, limit: Int)

        fun delete(ids: Set<String>)
    }
}

private class OrderedHistoryExperiment(private val db: ReplayDatabase, private val legacy: KeyValueStore) : OrderedRowsStore {
    private val ordered = OrderedRowDocuments(db)

    private fun <T> transaction(block: () -> T): T {
        db.begin()
        try {
            ordered.ensureSchema()
            val result = block()
            db.commit()
            return result
        } catch (failure: Throwable) {
            db.rollback()
            throw failure
        }
    }

    override fun <T> editOrderedRows(
        key: String,
        importLegacy: (String?) -> List<Row>,
        edit: OrderedRowsStore.Editor.() -> T,
    ): T {
        return transaction {
            ordered.edit(key, loadLegacy = {
                legacy.withFreshSnapshot { importLegacy(legacy.getString(key)) }
            }, edit = edit)
        }
    }

    override fun clearOrderedRows(key: String) {
        transaction { ordered.clear(key) }
        // The committed marker prevents re-import even if deleting the old file key fails.
        legacy.withFreshSnapshot { legacy.putStringDurably(key, null) }
    }
}

class OrderedHistoryExperimentTest {
    @Test fun sqliteModeProbeObservesReopenedFileWithoutChangingItsModeOrSchema() {
        val file = Files.createTempFile("ordered-mode-fixture", ".db")
        try {
            SqliteReplay(file.toString()).use { db ->
                db.execute("CREATE TABLE fixture(value TEXT)")
                db.execute("INSERT INTO fixture VALUES ('preserved')")
            }
            // Set modes only on this disposable fixture to simulate a changed database environment.
            for (mode in listOf("delete", "wal", "delete")) {
                SqliteReplay(file.toString()).use { db ->
                    assertEquals(mode, db.query("PRAGMA journal_mode=$mode") { it.text(0) }.single())
                }
                SqliteReplay(file.toString()).use { db ->
                    val tables = "SELECT name FROM sqlite_master ORDER BY name"
                    val before = db.query(tables) { it.text(0) }
                    assertEquals(mode, db.query("PRAGMA journal_mode") { it.text(0) }.single())
                    assertEquals(mode, db.query("PRAGMA journal_mode") { it.text(0) }.single())
                    assertEquals(before, db.query(tables) { it.text(0) })
                    assertEquals(listOf("preserved"), db.query("SELECT value FROM fixture") { it.text(0) })
                    assertEquals(0, db.writes)
                }
            }
        } finally {
            Files.deleteIfExists(file)
        }
    }

    @Test fun orderedRowsKeepNewestTieFirstWithoutDecodingUnrelatedValues() {
        val old = keyValueStore("ordered-row-${System.nanoTime()}")
        val a = OrderedRowsStore.Row("甲'🍎", 10, "first")
        val b = OrderedRowsStore.Row("乙", 10, "second")
        val c = OrderedRowsStore.Row("丙", 10, "third")
        try {
            old.putString("history", "legacy")
            SqliteReplay().use { db ->
                val store = OrderedHistoryExperiment(db, old)
                assertEquals(listOf(a, b), store.editOrderedRows("history", {
                    assertEquals("legacy", it)
                    listOf(a, b, a.copy(order = 1))
                }) { list() })
                val unusedImport: (String?) -> List<OrderedRowsStore.Row> = { error("already imported") }
                db.queries.clear()
                assertEquals(a, store.editOrderedRows("history", unusedImport) { get(a.id) })
                assertTrue(db.queries.any { "AND id=" in it })
                assertTrue(db.queries.none { "ORDER BY" in it })
                store.editOrderedRows("history", unusedImport) {
                    upsertAndTrim(c, 2)
                    assertEquals(listOf(c, a), list())
                    upsertAndTrim(a.copy(order = -1), 2)
                    assertEquals(listOf(c, a.copy(order = -1)), list())
                    delete(setOf(c.id))
                }
                assertEquals(listOf(a.copy(order = -1)), store.editOrderedRows("history", unusedImport) { list() })
            }
        } finally {
            old.clear()
        }
    }

    @Test fun orderedCleanupCommitsTombstoneBeforeDeletingLegacyAndDoesNotImport() {
        val old = keyValueStore("ordered-clear-${System.nanoTime()}")
        try {
            old.putString("history", "an unreadable document")
            SqliteReplay().use { db ->
                val store = OrderedHistoryExperiment(db, old)
                db.failCommit = true
                assertFails { store.clearOrderedRows("history") }
                assertEquals("an unreadable document", old.getString("history"))
                db.failCommit = false
                store.clearOrderedRows("history")
                assertNull(old.getString("history"))
                old.putString("history", "stale rewrite")
                assertTrue(store.editOrderedRows("history", { error("tombstone forbids import") }) { list().isEmpty() })
            }
        } finally {
            old.clear()
        }
    }

    @Test fun committedRowsSurviveReopenAndFailedWritesRollBack() {
        val file = Files.createTempFile("ordered-history-test", ".db")
        val legacy = keyValueStore("ordered-reopen-${System.nanoTime()}")
        val row = Row("file://docs/甲'.pdf", 10, """{"name":"甲🍎","label":null}""")
        try {
            legacy.putStringDurably("history", "legacy fixture")
            SqliteReplay(file.toString()).use { db ->
                val store = OrderedHistoryExperiment(db, legacy)
                assertEquals(row, store.editOrderedRows("history", { listOf(row) }) { get(row.id) })
                db.failCommit = true
                assertFails { store.editOrderedRows("history", { error("already imported") }) { delete(setOf(row.id)) } }
                db.failCommit = false
            }
            SqliteReplay(file.toString()).use { db ->
                val store = OrderedHistoryExperiment(db, legacy)
                assertEquals(listOf(row), store.editOrderedRows("history", { error("already imported") }) { list() })
                store.clearOrderedRows("history")
                legacy.putStringDurably("history", "stale fixture")
                assertTrue(store.editOrderedRows("history", { error("tombstone forbids import") }) { list().isEmpty() })
            }
        } finally {
            legacy.clear()
            Files.deleteIfExists(file)
        }
    }
}

private fun quote(s: String): String {
    require('\u0000' !in s)
    return "'" + s.replace("'", "''") + "'"
}

/** SQLite experiment. Included only in the JVM test source set. */
private class OrderedRowDocuments(private val db: ReplayDatabase) {
    fun ensureSchema() {
        db.execute("CREATE TABLE IF NOT EXISTS ordered_documents(k TEXT PRIMARY KEY)")
        db.execute(
            "CREATE TABLE IF NOT EXISTS ordered_entries(" +
                "k TEXT NOT NULL, id TEXT NOT NULL, rank INTEGER NOT NULL, seq INTEGER NOT NULL, " +
                "value TEXT NOT NULL, PRIMARY KEY(k,id))",
        )
        db.execute(
            "CREATE INDEX IF NOT EXISTS ordered_entry_rank ON ordered_entries(k,rank DESC,seq DESC)",
        )
    }

    fun <T> edit(
        key: String,
        loadLegacy: () -> List<Row>,
        edit: OrderedRowsStore.Editor.() -> T,
    ): T {
        val k = quote(key)
        if (db.query("SELECT 1 FROM ordered_documents WHERE k=$k") { it.long(0) }.isEmpty()) {
            loadLegacy().forEachIndexed { position, row ->
                db.execute(
                    "INSERT OR IGNORE INTO ordered_entries(k,id,rank,seq,value) " +
                        "VALUES($k,${quote(row.id)},${row.order},${-position.toLong()},${quote(row.value)})",
                )
            }
            markInitialized(k)
        }
        val editor = Editor(k)
        return try {
            editor.edit()
        } finally {
            editor.active = false
        }
    }

    fun clear(key: String) {
        val k = quote(key)
        db.execute("DELETE FROM ordered_entries WHERE k=$k")
        markInitialized(k)
    }

    private fun markInitialized(k: String) {
        db.execute("INSERT OR IGNORE INTO ordered_documents(k) VALUES($k)")
    }

    private inner class Editor(private val k: String) : OrderedRowsStore.Editor {
        var active = true

        override fun get(id: String): Row? {
            check(active)
            return db.query(
                "SELECT id,rank,value FROM ordered_entries WHERE k=$k AND id=${quote(id)}",
                ::readRow,
            ).singleOrNull()
        }

        override fun list(): List<Row> {
            check(active)
            return db.query(
                "SELECT id,rank,value FROM ordered_entries WHERE k=$k ORDER BY rank DESC,seq DESC",
                ::readRow,
            )
        }

        override fun upsertAndTrim(row: Row, limit: Int) {
            check(active)
            require(limit >= 0)
            val id = quote(row.id)
            val rank = row.order
            val value = quote(row.value)
            db.execute(
                """
                INSERT INTO ordered_entries(k,id,rank,seq,value)
                VALUES($k,$id,$rank,(SELECT COALESCE(MAX(seq), 0) + 1 FROM ordered_entries WHERE k=$k AND rank=$rank),$value)
                ON CONFLICT(k,id) DO UPDATE SET rank=excluded.rank,seq=excluded.seq,value=excluded.value
                WHERE ordered_entries.rank <> excluded.rank OR ordered_entries.value <> excluded.value OR EXISTS (
                    SELECT 1 FROM ordered_entries AS newer
                    WHERE newer.k=$k AND newer.rank=$rank AND newer.seq > ordered_entries.seq
                )
                """.trimIndent(),
            )
            db.execute(
                "DELETE FROM ordered_entries WHERE k=$k AND id IN (" +
                    "SELECT id FROM ordered_entries WHERE k=$k ORDER BY rank DESC,seq DESC LIMIT -1 OFFSET $limit)",
            )
        }

        override fun delete(ids: Set<String>) {
            check(active)
            for (batch in ids.chunked(100)) {
                db.execute(
                    "DELETE FROM ordered_entries WHERE k=$k AND id IN (${batch.joinToString(transform = ::quote)})",
                )
            }
        }
    }

    private fun readRow(row: ReplayRow) = Row(row.text(0), row.long(1), row.text(2))
}
