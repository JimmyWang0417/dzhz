package com.xjtu.toolbox.data

import android.app.Application
import androidx.room.Room
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecordDatabaseTest {
    private val first = RecordPart("messages", "same", 0, "item")
    private val second = RecordPart("readAt", "same", 1, "100")

    private fun withDatabase(block: (RecordDatabase) -> Unit) = runBlocking(Dispatchers.IO) {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), RecordDatabase::class.java)
            .build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    @Test fun orderedPartsAndEmptyValuesSurviveUntilExplicitRemoval() = withDatabase { db ->
        val dao = db.records()
        assertNull(dao.read("a", "data"))
        dao.applyChanges("a", false, mapOf("data" to listOf(second, first), "empty" to emptyList()))
        assertEquals(listOf(first, second), dao.read("a", "data"))
        assertEquals(emptyList<RecordPart>(), dao.read("a", "empty"))
        assertEquals(setOf("data", "empty"), dao.keys("a"))
        dao.applyChanges("a", false, mapOf("data" to null))
        assertNull(dao.read("a", "data"))
        dao.applyChanges("a", false, mapOf("data" to emptyList()))
        assertEquals(emptyList<RecordPart>(), dao.read("a", "data"))
    }

    @Test fun clearIsScopedAndFailedBatchRollsBack() = withDatabase { db ->
        val dao = db.records()
        for (store in listOf("a", "b")) dao.applyChanges(store, false, mapOf("old" to listOf(first)))
        assertThrows(IllegalArgumentException::class.java) {
            dao.applyChanges("a", true, mapOf("new" to listOf(second), "bad" to listOf(first, first)))
        }
        assertEquals(setOf("old"), dao.keys("a"))
        assertEquals(listOf(first), dao.read("a", "old"))
        dao.applyChanges("a", true, mapOf("new" to listOf(second)))
        assertEquals(setOf("new"), dao.keys("a"))
        assertEquals(listOf(first), dao.read("b", "old"))
        dao.applyChanges("a", true, emptyMap())
        assertEquals(setOf("b"), dao.stores())
    }

    @Test fun appendUsesInsertionOrderAndPrunesByTimestampIncludingTheBoundary() = withDatabase { db ->
        val dao = db.records()
        val original = listOf(
            RecordPart("list", "50", 0, "first", 50),
            RecordPart("list", "10", 1, "expired", 10),
            RecordPart("list", "#1:50", 2, "second", 50),
        )
        dao.applyChanges("a", false, mapOf("marks" to original))
        dao.applyChanges("b", false, mapOf("marks" to original))
        dao.appendMark("a", "third", 50, 10, 4)
        assertEquals(listOf("first", "second", "third"), dao.read("a", "marks")!!.map { it.payload })
        dao.appendMark("a", "clock reset", 22, 0, 3)
        assertEquals(listOf("second", "third", "clock reset"), dao.read("a", "marks")!!.map { it.payload })
        assertEquals("clock reset", dao.lastMark("a"))
        assertEquals(original, dao.read("b", "marks"))
        dao.appendMark("a", "new", 100, 50, 3)
        assertEquals(listOf("new"), dao.read("a", "marks")!!.map { it.payload })
    }

    @Test fun unsupportedLegacyMarksCannotBeTrimmed() = withDatabase { db ->
        val dao = db.records()
        val legacy = listOf(RecordPart("raw", "", 0, "["))
        dao.applyChanges("a", false, mapOf("marks" to legacy))
        assertEquals(false, dao.supportsMarks("a"))
        assertThrows(IllegalStateException::class.java) { dao.appendMark("a", "new", 50, 40, 2) }
        assertEquals(legacy, dao.read("a", "marks"))
    }

    @Test fun largeEditOnlyWritesChangedPayloads() = withDatabase { db ->
        val dao = db.records()
        val original = List(4000) { RecordPart("marks", it.toString(), it, "payload-$it") }
        dao.applyChanges("a", false, mapOf("marks" to original))
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TABLE writes (id TEXT)")
        for (operation in listOf("INSERT", "UPDATE OF payload")) {
            sql.execSQL(
                "CREATE TRIGGER audit_${operation.take(6)} AFTER $operation ON record_parts " +
                    "BEGIN INSERT INTO writes VALUES (NEW.id); END",
            )
        }
        val edited = original.drop(1).mapIndexed { i, item ->
            if (i == 0) item.copy(position = i, payload = "changed") else item.copy(position = i)
        }
        repeat(2) { dao.applyChanges("a", false, mapOf("marks" to edited)) }
        assertEquals(edited, dao.read("a", "marks"))
        sql.query("SELECT COUNT(*) FROM writes").use {
            it.moveToFirst()
            assertEquals(1, it.getInt(0))
        }
    }
}
