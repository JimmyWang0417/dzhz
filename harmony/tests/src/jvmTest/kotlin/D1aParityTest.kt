package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.ReplayDatabase
import com.xjtu.toolbox.platform.ReplayRow
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.RowSnapshotStore
import com.xjtu.toolbox.platform.WRITTEN_AT_SUFFIX
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class D1aParityTest {

    private val safeAssetName = Regex("^[a-z0-9][a-z0-9._-]*$")
    private val maxRawFileBytes = 4 * 1024 * 1024

    private fun readResource(path: String): ByteArray {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream(path)) { "Missing resource: $path" }
        return stream.use { it.readBytes() }
    }

    @Test
    fun externalJsonAssetsPassOhosRawFileConstraintsAndDecode() {
        val entries = listOf(
            "content/changelog.json",
            "content/library-plans.json",
            "termreport/project-story-snapshot.json",
        )
        for (entry in entries) {
            val name = entry.substringAfterLast('/')
            assertTrue(safeAssetName.matches(name), "Asset name rejected by OHOS regex: $name")
            assertFalse(".." in name, "Asset name must not contain '..': $name")
            val bytes = readResource(entry)
            assertTrue(bytes.size in 1..maxRawFileBytes, "Asset size out of range: $entry (${bytes.size})")
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            val parsed = Json.parseToJsonElement(text)
            when (name) {
                "changelog.json" -> assertTrue((parsed as JsonArray).isNotEmpty())
                "library-plans.json" -> assertTrue((parsed as JsonObject).isNotEmpty())
                "project-story-snapshot.json" -> {
                    val obj = parsed as JsonObject
                    assertTrue((obj["date"] as? JsonPrimitive)?.content.orEmpty().isNotBlank())
                    assertTrue((obj["born"] as? JsonPrimitive)?.content.orEmpty().isNotBlank())
                }
            }
        }
    }

    @Test
    fun rowDocumentsNotifiesOnlyAfterCommittedMutationsAndOutsideLock() {
        val db = SqliteReplayDatabase()
        try {
            val legacy = TrackingLegacyStore(mutableMapOf("items" to """[{"id":1,"v":"a"}]"""))
            var notifications = 0
            var lockStateAtNotify = true
            val store = RowDocuments(
                db = db,
                legacy = legacy,
                format = { key -> CollectionRows.Format.JSON.takeIf { key == "items" } },
            ).withWriteObserver {
                notifications++
                lockStateAtNotify = db.inLock || legacy.inLock
            }

            // Pure legacy-to-RDB migration on read must not emit a write notification.
            assertEquals("""[{"id":1,"v":"a"}]""", store.getString("items"))
            assertEquals(0, notifications)

            // Repeating the exact same row document is a no-op.
            store.putString("items", """[{"id":1,"v":"a"}]""")
            assertEquals(0, notifications)

            // Actual row mutation notifies once strictly outside locks.
            store.putString("items", """[{"id":1,"v":"b"}]""")
            assertEquals(1, notifications)
            assertFalse(lockStateAtNotify)

            // Rolled-back editRows must not notify.
            assertFailsWith<IllegalStateException> {
                store.editRows("items") {
                    append(emptyList(), JsonObject(mapOf("id" to JsonPrimitive(2), "v" to JsonPrimitive("x"))))
                    error("rollback")
                }
            }
            assertEquals(1, notifications)

            // Committed editRows notifies once outside locks.
            store.editRows("items") {
                append(emptyList(), JsonObject(mapOf("id" to JsonPrimitive(2), "v" to JsonPrimitive("c"))))
            }
            assertEquals(2, notifications)
            assertFalse(lockStateAtNotify)

            // Non-row delegated writes consume pending legacy notification outside locks.
            store.putBoolean("flag", true)
            assertEquals(3, notifications)
            assertFalse(lockStateAtNotify)
            store.putInt("count", 42)
            assertEquals(4, notifications)
            assertFalse(lockStateAtNotify)

            // No-op delegated write does not notify.
            store.putInt("count", 42)
            assertEquals(4, notifications)

            // Clearing non-empty store notifies; clearing empty store does not.
            store.clear()
            assertEquals(5, notifications)
            assertFalse(lockStateAtNotify)
            store.clear()
            assertEquals(5, notifications)

            // Erasing non-empty row data notifies; erasing already-empty store does not.
            store.putString("items", """[{"id":3}]""")
            assertEquals(6, notifications)
            store.erasePartition()
            assertEquals(7, notifications)
            assertFalse(lockStateAtNotify)
            store.erasePartition()
            assertEquals(7, notifications)

            // Erasing when only legacy has data still notifies outside locks.
            legacy.seed("scalar", "v")
            store.erasePartition()
            assertEquals(8, notifications)
            assertFalse(lockStateAtNotify)
        } finally {
            db.close()
        }
    }

    @Test
    fun accountCleanupCoversPidaiBudgetStudySeatAndWrittenAtKeys() {
        assertTrue("pidai_budget" in AccountPreferences.names)
        assertTrue("pidai_tasks" in AccountPreferences.names)
        assertTrue("study_seat" in AccountPreferences.names)

        val account = "test_${UUID.randomUUID().toString().replace("-", "")}"
        val other = "other_${UUID.randomUUID().toString().replace("-", "")}"
        val suffix = AccountContext.suffixFor(account)
        val otherSuffix = AccountContext.suffixFor(other)

        val budget = keyValueStore("pidai_budget$suffix")
        val tasks = keyValueStore("pidai_tasks$suffix")
        val seat = keyValueStore("study_seat$suffix")
        val otherBudget = keyValueStore("pidai_budget$otherSuffix")
        val sharedFavs = keyValueStore("library_favorites")
        val sharedUnavailable = keyValueStore("term_report_unavailable")

        try {
            budget.putString("day", "2026-12-25")
            budget.putInt("count", 3)
            tasks.putString("tasks", "[]")
            seat.putString("seat", """{"room":"A101"}""")
            otherBudget.putString("day", "2026-12-25")
            sharedFavs.putString("seat$suffix", "1")
            sharedFavs.putString("seat$otherSuffix", "2")
            sharedUnavailable.putString("$account|2026", "1")
            sharedUnavailable.putString("$other|2026", "1")

            assertNotNull(budget.getString("day$WRITTEN_AT_SUFFIX"))
            assertNotNull(sharedFavs.getString("seat$suffix$WRITTEN_AT_SUFFIX"))

            AccountPreferences.clearSavedData(account, savedIds = listOf(account, other))
            AccountPreferences.clearSharedKeys(account)

            assertNull(budget.getString("day"))
            assertNull(budget.getString("day$WRITTEN_AT_SUFFIX"))
            assertNull(tasks.getString("tasks"))
            assertNull(tasks.getString("tasks$WRITTEN_AT_SUFFIX"))
            assertNull(seat.getString("seat"))
            assertNull(seat.getString("seat$WRITTEN_AT_SUFFIX"))

            assertEquals("2026-12-25", otherBudget.getString("day"))
            assertNull(sharedFavs.getString("seat$suffix"))
            assertNull(sharedFavs.getString("seat$suffix$WRITTEN_AT_SUFFIX"))
            assertEquals("2", sharedFavs.getString("seat$otherSuffix"))
            assertNull(sharedUnavailable.getString("$account|2026"))
            assertEquals("1", sharedUnavailable.getString("$other|2026"))
        } finally {
            budget.erasePartition()
            tasks.erasePartition()
            seat.erasePartition()
            otherBudget.erasePartition()
            sharedFavs.remove("seat$suffix")
            sharedFavs.remove("seat$otherSuffix")
            sharedUnavailable.remove("$account|2026")
            sharedUnavailable.remove("$other|2026")
        }
    }

    private class SqliteReplayDatabase : ReplayDatabase {
        private val connection = DriverManager.getConnection("jdbc:sqlite::memory:")
        override val readsOwnWrites: Boolean = true
        var inLock = false
            private set

        override fun begin() {
            inLock = true
            connection.createStatement().use { it.execute("BEGIN IMMEDIATE") }
        }

        override fun commit() {
            try {
                connection.createStatement().use { it.execute("COMMIT") }
            } finally {
                inLock = false
            }
        }

        override fun rollback() {
            try {
                connection.createStatement().use { it.execute("ROLLBACK") }
            } finally {
                inLock = false
            }
        }

        override fun execute(sql: String) {
            connection.createStatement().use { it.execute(sql) }
        }

        override fun <T> query(sql: String, read: (ReplayRow) -> T): List<T> =
            connection.createStatement().use { statement ->
                statement.executeQuery(sql).use { rs ->
                    val out = mutableListOf<T>()
                    val row = object : ReplayRow {
                        override fun long(column: Int): Long = rs.getLong(column + 1)
                        override fun text(column: Int): String = rs.getString(column + 1)
                    }
                    while (rs.next()) out += read(row)
                    out
                }
            }

        fun close() {
            connection.close()
        }
    }

    private class TrackingLegacyStore(private val data: MutableMap<String, String>) : RowSnapshotStore {
        private var pending = false
        var inLock = false
            private set

        fun seed(key: String, value: String) {
            data[key] = value
        }

        override fun <T> withRowCommit(commit: () -> Unit, block: () -> T): T = synchronizedBlock(this) {
            inLock = true
            try {
                block().also { commit() }
            } finally {
                inLock = false
            }
        }

        override fun hasPendingChange(key: String): Boolean = false

        override fun consumePendingWrite(): Boolean = synchronizedBlock(this) {
            pending.also { pending = false }
        }

        override fun <T> withFreshSnapshot(block: () -> T): T = synchronizedBlock(this) {
            inLock = true
            try {
                block()
            } finally {
                inLock = false
            }
        }

        override fun getString(key: String): String? = data[key]

        override fun putString(key: String, value: String?) {
            val prev = data[key]
            if (value == null) data.remove(key) else data[key] = value
            if (prev != value) pending = true
        }

        override fun getBoolean(key: String, default: Boolean): Boolean = data[key]?.toBooleanStrictOrNull() ?: default
        override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
        override fun getInt(key: String, default: Int): Int = data[key]?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) = putString(key, value.toString())
        override fun getStringSet(key: String): Set<String>? = data[key]?.split('\u0000')?.filter { it.isNotEmpty() }?.toSet()
        override fun putStringSet(key: String, value: Set<String>) = putString(key, value.joinToString("\u0000"))
        override fun remove(key: String) = putString(key, null)
        override fun contains(key: String): Boolean = key in data
        override fun keys(): Set<String> = data.keys.toSet()

        override fun clear() {
            if (data.isNotEmpty()) pending = true
            data.clear()
        }

        override fun erasePartition() = clear()
    }
}
