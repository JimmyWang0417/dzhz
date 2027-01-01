package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.RowSnapshotStore
import com.xjtu.toolbox.platform.SnapshotTransaction
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.*

class MixedRowSnapshotTest {
    private val schedule = "schedule_2026"
    private val activity = "lms_activities_12"
    private val courses = "custom_courses"
    private val layout = checkNotNull(CollectionRows.layout("mobile_schedule_account_fixture"))

    private class File(initial: Map<String, String>) : RowSnapshotStore,
        KeyValueStore by keyValueStore("row-file-stub-${System.nanoTime()}") {
        var disk = initial
        var locked = false
        var reads = 0
        var failStage = false
        var failPublish = false
        val published = mutableListOf<Map<String, String>>()
        val snapshot = SnapshotTransaction(
            initial = { disk },
            reload = { check(locked); reads++; disk },
            persist = { next, commit ->
                check(locked && !failStage)
                commit()
                check(!failPublish)
                published += next
                disk = next
            },
            acquire = { check(!locked); locked = true; 1 },
            release = { check(locked); locked = false },
        )
        override fun getString(key: String) = snapshot.data[key]
        override fun putString(key: String, value: String?) = snapshot.edit {
            if (value == null) remove(key) else put(key, value)
        }
        override fun putStringDurably(key: String, value: String?) = putString(key, value)
        override fun clear() = snapshot.edit { clear() }
        override fun keys() = snapshot.data.keys
        override fun <T> withFreshSnapshot(block: () -> T): T = snapshot.fresh(block)
        override fun <T> withRowCommit(commit: () -> Unit, block: () -> T): T = snapshot.withCommit(commit, block)
        override fun hasPendingChange(key: String) = snapshot.hasPendingChange(key)
    }

    @Test fun failedClearAndNestedEditsPreserveTimetableAndRows() {
        val original = mapOf(schedule to "old")
        val file = File(original)
        SqliteReplay().use { db ->
            val store = RowDocuments(db, file, layout)
            store.putString(courses, "[]")
            db.failCommit = true
            assertFailsWith<IllegalStateException> { store.clear() }
            assertEquals(original, file.disk)
            assertEquals("old", store.getString(schedule))
            assertFailsWith<IllegalStateException> {
                store.editRows(courses) {
                    store.withFreshSnapshot {
                        store.putString(schedule, "new")
                        assertEquals("new", store.getString(schedule))
                    }
                    put(emptyList(), JsonPrimitive("changed"))
                }
            }
            assertEquals(original, file.disk)
            assertEquals("old", store.getString(schedule))
            assertTrue(file.published.isEmpty())
            assertFalse(file.locked)
            db.failCommit = false
            assertEquals("[]", store.getString(courses))
            file.failStage = true
            assertFailsWith<IllegalStateException> { store.clear() }
            file.failStage = false
            assertEquals("[]", store.getString(courses))
            assertEquals(original, file.disk)
            store.withFreshSnapshot {
                store.clear()
                store.putString(schedule, "replacement")
            }
            assertEquals(listOf(mapOf(schedule to "replacement")), file.published)
            assertNull(store.getString(courses))
            assertFalse(file.locked)
        }
    }

    @Test fun delayedCleanupMarkerRetriesAfterFailedPublishWithoutRestoringSignedData() {
        val unsafe = "1\n" + """[{"id":1,"replayDownloadUrls":["https://example.invalid/signed"]}]"""
        val safe = "1\n" + """[{"id":1}]"""
        val file = File(mapOf(activity to unsafe, schedule to "old"))
        SqliteReplay().use { db ->
            val store = RowDocuments(db, file, layout)
            fun markers() = db.query("SELECT COUNT(*) FROM activity_sanitization") { it.long(0) }.single()
            db.failCommit = true
            assertFailsWith<IllegalStateException> {
                store.withFreshSnapshot {
                    store.putString(schedule, "new")
                    assertEquals(safe, store.getString(activity))
                }
            }
            assertTrue(file.published.isEmpty())
            assertFalse(file.locked)
            db.failCommit = false
            file.failPublish = true
            assertFailsWith<IllegalStateException> {
                store.withFreshSnapshot { assertEquals(safe, store.getString(activity)) }
            }
            assertEquals(0L, markers())
            assertEquals("old", file.disk[schedule])
            assertEquals(unsafe, file.disk[activity])
            file.failPublish = false
            assertEquals(safe, store.getString(activity))
            assertEquals(safe, file.disk[activity])
            assertEquals(1L, markers())
            val reads = file.reads
            store.editRows(activity) { assertEquals(1L, stamp) }
            assertEquals(reads, file.reads)
            db.failCommit = true
            assertFailsWith<IllegalStateException> { store.clear() }
            assertTrue(file.published.all { it[activity] == safe })
            assertEquals(safe, file.disk[activity])
            assertFalse(file.locked)
        }
    }
}
