package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.jiaocai1.JsonJiaocai1ShelfStore
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.RowDocuments
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Run with the Harmony JVM contracts after adding the two real shelf sources to the source set.
class LegacyShelfRowsContractTest {
    @Test fun numericAndStringBookNumbersShareOneLogicalRecord() = runBlocking {
        val key = JsonJiaocai1ShelfStore.KEY_ROWS
        val legacy = keyValueStore("legacy-shelf-${System.nanoTime()}")
        try {
            legacy.putStringDurably(key, """[{"ssno":123,"title":"数字书号"},{"ssno":"00123","title":"前导零"},{"ssno":456,"title":"待删除"}]""")
            SqliteReplay().use { db ->
                val layout = checkNotNull(CollectionRows.layout("jiaocai1_shelf"))
                val storage = RowDocuments(db, legacy, layout)
                val shelf = JsonJiaocai1ShelfStore(storage, requirePersistence = true)
                val book = checkNotNull(shelf.get("123"))
                assertEquals("数字书号", book.title)
                shelf.updateProgress("123", 4, 8, 12)
                val reopened = JsonJiaocai1ShelfStore(RowDocuments(db, legacy, layout), requirePersistence = true)
                assertEquals(4, reopened.get("123")?.lastReadIndex)
                reopened.delete("456")
                assertNull(reopened.get("456"))
                reopened.upsert(book.copy(title = "新书名"))
                assertEquals(2, Json.parseToJsonElement(checkNotNull(storage.getString(key))).jsonArray.size)
                assertEquals("新书名", reopened.get("123")?.title)
                assertEquals("前导零", reopened.get("00123")?.title)
                reopened.delete("123")
                assertEquals(listOf("00123"), reopened.observeAll().first().map { it.ssno })
            }
        } finally {
            legacy.clear()
        }
    }
}
