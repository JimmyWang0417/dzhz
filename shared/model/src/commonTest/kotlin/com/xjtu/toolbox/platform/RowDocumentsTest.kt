package com.xjtu.toolbox.platform

import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RowDocumentsTest {
    // Emulate the separate reader's empty initial snapshot. Within each transaction
    // RowDocuments must merge its own pending changes into this view.
    private class EmptyReader : ReplayDatabase {
        override val readsOwnWrites = false
        val commands = mutableListOf<String>()
        var failCommit = false
        var rollbacks = 0
        override fun execute(sql: String) { commands += sql }
        override fun <T> query(sql: String, read: (ReplayRow) -> T): List<T> = emptyList()
        override fun begin() {}
        override fun commit() { check(!failCommit) }
        override fun rollback() { rollbacks++ }
    }

    private class Legacy : RowSnapshotStore {
        val values = mutableMapOf<String, String>()
        var pending = false
        override fun <T> withFreshSnapshot(block: () -> T) = block()
        override fun <T> withRowCommit(commit: () -> Unit, block: () -> T): T = block().also { commit() }
        override fun hasPendingChange(key: String) = false
        override fun consumePendingWrite() = pending.also { pending = false }
        override fun getString(key: String) = values[key]
        override fun putString(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) = error("unused")
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) = error("unused")
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) = error("unused")
        override fun keys() = values.keys.toSet()
        override fun contains(key: String) = key in values
        override fun remove(key: String) { values.remove(key) }
        override fun clear() = values.clear()
        override fun replaceAllDurably(entries: Map<String, String>) {
            values.clear()
            values.putAll(entries)
        }
    }

    private val db = EmptyReader()
    private val legacy = Legacy()
    private val rows = RowDocuments(db, legacy, checkNotNull(CollectionRows.layout("mobile_schedule_guest")))
    private val courses = "custom_courses"

    @Test
    fun bulkReplacementCannotBypassRowsAndTombstones() {
        legacy.values[courses] = "old"
        rows.withFreshSnapshot {
            rows.remove(courses)
            assertFailsWith<UnsupportedOperationException> { rows.replaceAllDurably(mapOf(courses to "[]")) }
            assertNull(rows.getString(courses))
            assertEquals("old", legacy.values[courses])
        }
    }

    @Test
    fun malformedLegacyValueRemainsRecoverableWithoutPartialMigration() {
        val broken = """[{"id":1"""
        legacy.values[courses] = broken
        assertEquals(broken, rows.getString(courses))
        assertTrue(rows.contains(courses))
        assertFailsWith<IllegalArgumentException> { rows.editRows(courses) { append(emptyList(), JsonPrimitive(1)) } }
        assertFalse(db.commands.any { "INTO entries" in it || "INTO documents" in it })
        rows.withFreshSnapshot {
            rows.evictCachedValue(courses)
            assertFalse(rows.contains(courses))
            assertFalse(legacy.contains(courses))
        }
    }

    @Test
    fun malformedActivityCannotReturnUnsanitizedMediaButCanBeEvicted() {
        val key = "lms_activities_1"
        legacy.values[key] = "1\n" + """[{"replayDownloadUrls":["private"]"""
        assertNull(rows.getString(key))
        assertTrue(rows.contains(key))
        rows.evictCachedValue(key)
        assertFalse(legacy.contains(key))
    }

    @Test
    fun migrationAcceptsAppJsonAndDatabaseErrorsStillPropagate() {
        val value = """[{id:1,score:NaN,weight:Infinity}]"""
        legacy.values[courses] = value
        assertEquals(AppJson.parseToJsonElement(value), AppJson.parseToJsonElement(checkNotNull(rows.getString(courses))))
        assertTrue(db.commands.any { "INTO documents" in it })
        db.failCommit = true
        assertFailsWith<IllegalStateException> { rows.getString(courses) }
        assertEquals(1, db.rollbacks)
    }

    @Test
    fun failedTransactionDoesNotConsumePendingWriteAndClearRemovesSanitization() {
        var notifications = 0
        rows.withWriteObserver { notifications++ }
        legacy.pending = true
        db.failCommit = true
        assertFailsWith<IllegalStateException> { rows.getString(courses) }
        assertTrue(legacy.pending)
        assertEquals(0, notifications)
        db.failCommit = false
        rows.clear()
        assertEquals(1, notifications)
        assertFalse(legacy.pending)
        assertTrue("DELETE FROM activity_sanitization" in db.commands)
    }

    @Test
    fun nullIdentityFallsBackAndEvictedIdentifiersAreReusable() {
        val item = AppJson.parseToJsonElement("""{"id":null,"ssno":"book"}""")
        val id = CollectionRows.id("book")
        val root = emptyList<String>()
        rows.editRows(courses) {
            append(root, item)
            assertEquals(listOf(id), rowKeys(root))
            assertTrue(appendBounded(root, item, { _, _ -> true }, 1))
            assertEquals(listOf(id), rowKeys(root))
            assertTrue(appendBounded(root, item, { _, _ -> false }, 1))
            assertEquals(listOf(id), rowKeys(root))
            assertEquals(listOf(item), find(root, id))
        }
    }
}
