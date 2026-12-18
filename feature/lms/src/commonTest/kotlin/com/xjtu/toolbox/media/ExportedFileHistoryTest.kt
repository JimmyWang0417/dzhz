package com.xjtu.toolbox.media

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExportedFileHistoryTest {
    @Test
    fun lateCompletionCannotRestoreClearedHistory() = runTest {
        val store = FakeStore()
        val history = ExportedFileHistory("account-a", store) {}
        history.record(file(1))
        ExportedFileHistory.clear(store)
        assertFailsWith<IllegalStateException> { history.record(file(2)) { false } }
        assertTrue(history.records().isEmpty())
        assertTrue(store.keys().isEmpty())
    }

    @Test
    fun recordsSurviveReopeningAndAreCappedAtTheNewest100() = runTest {
        val store = FakeStore()
        val history = ExportedFileHistory("account-a", store) {}
        repeat(101) { history.record(file(it)) }
        val updated = file(50).copy(name = "updated.pdf", savedAt = 200L)
        history.record(updated)

        val reopened = ExportedFileHistory("account-a", store) {}
        val records = reopened.records()
        assertEquals(100, records.size)
        assertEquals(updated, records.first())
        assertEquals(file(1), records.last())
        assertEquals(1, records.count { it.uri == updated.uri })
        assertFalse(reopened.contains(file(0).uri))
        assertTrue(reopened.contains(updated.uri))
    }

    @Test
    fun usesTheStoreSuppliedByTheCallerWithoutAddingAccountToTheKey() = runTest {
        val firstStore = FakeStore()
        val secondStore = FakeStore()
        val first = ExportedFileHistory("account-a", firstStore) {}
        val second = ExportedFileHistory("account-b", secondStore) {}
        first.record(file(1))
        second.record(file(2))

        assertEquals(listOf(file(1)), first.list())
        assertEquals(listOf(file(2)), second.list())
        assertEquals(firstStore.keys(), secondStore.keys())
        assertEquals(1, firstStore.keys().size)
        assertTrue(firstStore.keys().none { "account-a" in it })
    }

    @Test
    fun opensOnlyCurrentRecordsAndBatchRemovalWritesOnlyHistory() = runTest {
        val store = FakeStore()
        val opened = mutableListOf<String>()
        val history = ExportedFileHistory(null, store) { opened += it }
        val picker = file(1)
        val local = file(2).copy(uri = "file:///Downloads/sample.pdf")
        val provider = file(3).copy(uri = "content://example.provider/document/sample.pdf")
        val unrecorded = file(4)
        listOf(picker, local, provider).forEach { history.record(it) }

        assertTrue(history.removesRecordsOnly)
        history.open(unrecorded)
        history.open(picker)
        val before = store.durableWrites
        history.deleteAll(listOf(picker, local))
        assertEquals(before + 1, store.durableWrites)
        history.open(picker)

        assertEquals(listOf(picker.uri), opened)
        assertEquals(listOf(provider), history.records())
        history.delete(provider)
        assertTrue(history.records().isEmpty())
    }

    @Test
    fun lmsMatchUsesOriginalNameSizeAndReadAccess() = runTest {
        val readable = mutableSetOf<String>()
        val history = ExportedFileHistory("account-a", FakeStore(), available = { it in readable }) {}
        val actual = file(1).copy(name = "Part_1.pdf", size = 25L,
            category = DownloadedFile.CATEGORY_LMS, lmsUploadName = "Part:1.pdf")
        val other = file(2).copy(name = "Part_1.pdf", size = 25L,
            category = DownloadedFile.CATEGORY_LMS, lmsUploadName = "Part?1.pdf")
        history.record(actual)
        history.record(other)
        readable += other.uri
        assertNull(history.findDownloaded("Part:1.pdf", 25L))
        readable += actual.uri
        assertEquals(actual, history.findDownloaded("Part:1.pdf", 25L))
        assertNull(history.findDownloaded("Part:1.pdf", 26L))
        assertEquals(other, history.findDownloaded("Part?1.pdf", 25L))
    }

    @Test
    fun rejectsRemoteLinksAndUriCredentialsBeforeWriting() = runTest {
        val store = FakeStore()
        val history = ExportedFileHistory(null, store) { error("unrecorded URI opened") }
        val rejected = listOf(
            "https://example.invalid/report.pdf",
            "blob:https://example.invalid/123",
            "file://user:pass@docs/sample.pdf",
            "file://docs/sample.pdf?token=example",
            "content://example.provider/sample.pdf#token",
        )
        for (uri in rejected) {
            val record = file(1).copy(uri = uri)
            assertFailsWith<IllegalArgumentException> { history.record(record) }
            assertFalse(history.contains(uri))
            history.open(record)
        }
        assertTrue(store.keys().isEmpty())
    }

    @Test
    fun restoresValidRowsFromCorruptDataAndCanRecoverAnInvalidSnapshot() = runTest {
        val store = FakeStore()
        val history = ExportedFileHistory(null, store) {}
        history.record(file(1))
        val key = store.keys().single()
        val valid = AppJson.encodeToString(DownloadedFile.serializer(), file(1))
        val unsafe = AppJson.encodeToString(
            DownloadedFile.serializer(),
            file(2).copy(uri = "https://example.invalid/report.pdf"),
        )
        store.putString(key, "[$valid, $unsafe, null, {\"name\": []}]")
        assertEquals(listOf(file(1)), history.records())
        history.record(file(3))
        assertEquals(listOf(file(3), file(1)), history.records())
        assertFalse("example.invalid" in store.getString(key).orEmpty())

        store.putString(key, "[")
        assertTrue(history.records().isEmpty())
        history.record(file(4))
        assertEquals(listOf(file(4)), history.records())
    }

    @Test
    fun storageFailuresDoNotSilentlyOverwriteOrClaimSuccess() = runTest {
        val store = FakeStore()
        val history = ExportedFileHistory(null, store) {}
        history.record(file(1))
        store.failWrite = true
        assertFailsWith<IllegalStateException> { history.record(file(2)) }
        assertFailsWith<IllegalStateException> { history.delete(file(1)) }
        assertEquals(listOf(file(1)), history.records())

        store.failWrite = false
        store.failRead = true
        assertTrue(history.records().isEmpty())
        assertFailsWith<IllegalStateException> { history.record(file(2)) }
        store.failRead = false
        assertEquals(listOf(file(1)), history.records())
        history.record(file(2))
        assertEquals(listOf(file(2), file(1)), history.records())
    }

    @Test
    fun concurrentMutationsAcrossInstancesDoNotLoseUpdates() = runTest {
        val store = FakeStore()
        val first = ExportedFileHistory(null, store) {}
        val second = ExportedFileHistory(null, store) {}
        repeat(20) { first.record(file(it)) }

        val jobs = (0 until 60).map { index ->
            launch(Dispatchers.Default) {
                if (index < 20) first.delete(file(index)) else second.record(file(index))
            }
        }
        jobs.forEach { it.join() }
        assertEquals((59 downTo 20).map(::file), first.records())
    }

    private fun file(id: Int) = DownloadedFile(
        name = "sample-$id.pdf",
        mimeType = "application/pdf",
        uri = "file://docs/storage/Download/sample-$id.pdf",
        savedAt = id.toLong(),
        size = 10,
    )

    private class FakeStore : KeyValueStore {
        private val lock = Any()
        private val strings = mutableMapOf<String, String>()
        var failRead = false
        var failWrite = false
        var durableWrites = 0
            private set

        override fun getString(key: String): String? = synchronizedBlock(lock) {
            check(!failRead)
            strings[key]
        }

        override fun putString(key: String, value: String?) {
            synchronizedBlock(lock) {
                if (value == null) strings.remove(key) else strings[key] = value
            }
        }

        override fun putStringDurably(key: String, value: String?) {
            check(!failWrite)
            putString(key, value)
            durableWrites++
        }

        override fun keys(): Set<String> = synchronizedBlock(lock) { strings.keys.toSet() }
        override fun contains(key: String) = getString(key) != null
        override fun getBoolean(key: String, default: Boolean): Boolean = error("unused")
        override fun putBoolean(key: String, value: Boolean): Unit = error("unused")
        override fun getInt(key: String, default: Int): Int = error("unused")
        override fun putInt(key: String, value: Int): Unit = error("unused")
        override fun getStringSet(key: String): Set<String>? = error("unused")
        override fun putStringSet(key: String, value: Set<String>): Unit = error("unused")
        override fun remove(key: String): Unit = error("unused")
        override fun clear(): Unit = error("unused")
    }
}
