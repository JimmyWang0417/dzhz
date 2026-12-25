package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class LocalPdfPolicyTest {
    private val local = "local:0123456789abcdef"

    @Test
    fun fileIdentifiersAndPagesUseTheLocalReaderContract() {
        assertEquals("0123456789abcdef", LocalPdfPolicy.idOf(local))
        listOf("0123456789abcdef", "local:../a", "local:0123456789abcdeF").forEach {
            assertNull(LocalPdfPolicy.idOf(it))
        }
        assertEquals("课程讲义", LocalPdfPolicy.titleOf(" 课程讲义.PDF "))
        assertEquals("本地 PDF", LocalPdfPolicy.titleOf(".pdf"))
        val pages = LocalPdfPolicy.handle(local, 3).pages
        assertEquals(listOf(0, 1, 2), pages.map { it.index })
        assertFailsWith<IllegalArgumentException> { LocalPdfPolicy.handle(local, 0) }
    }

    @Test
    fun reimportPreservesShelfIdentityAndClampsLastReadIndex() {
        val first = localPdfShelfRecord(local, "原题名", 8, 10, null).copy(lastReadIndex = 7)
        val updated = localPdfShelfRecord(local, "新文件名", 3, 20, first)
        assertEquals(first.copy(totalPages = 3, lastReadIndex = 2, lastReadAt = 20), updated)
    }

    @Test
    fun failedDurableWriteDoesNotPublishBookAndGuestShelfOnlyShowsLocalFiles() = runTest {
        val backend = keyValueStore("pdf-shelf-test-${UUID.randomUUID()}")
        var fail = true
        val storage = object : KeyValueStore by backend {
            override fun putStringDurably(key: String, value: String?) {
                check(!fail)
                backend.putStringDurably(key, value)
            }
        }
        try {
            val store = JsonJiaocai1ShelfStore(storage, requirePersistence = true)
            val record = localPdfShelfRecord(local, "讲义", 2, 10, null)
            assertFailsWith<IllegalStateException> { store.upsert(record) }
            assertNull(store.get(local))
            fail = false
            store.upsert(record)
            store.upsert(record.copy(ssno = "123456789", title = "远程教材"))
            assertEquals(listOf(record), LocalOnlyShelf(store).observeAll().first())
            assertEquals(record, JsonJiaocai1ShelfStore(storage, requirePersistence = true).get(local))
        } finally {
            backend.clear()
        }
    }
}
