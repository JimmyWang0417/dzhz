package com.xjtu.toolbox.media

import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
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
    @Test fun webExportsRetainTheMediaTypeAfterReopeningAndDoNotMatchCourseAttachments() = runTest {
        val store = ExportHistoryStore()
        val saved = sampleExport(1).copy(category = DownloadedFile.CATEGORY_OTHER)
        val history = ExportedFileHistory("A", store) {}
        history.record(saved)
        history.record(sampleExport(2).copy(category = DownloadedFile.CATEGORY_OTHER, mimeType = "application/pdf; private=data"))
        val reopened = ExportedFileHistory("A", store) {}
        assertEquals("application/pdf", reopened.records().single { it.uri == saved.uri }.mimeType)
        assertEquals("application/octet-stream", reopened.records().single { it.uri != saved.uri }.mimeType)
        assertNull(reopened.findDownloaded(saved.name, saved.size))
    }

    @Test fun lmsExportRequiresAConfirmedLocalFileAndDistinguishesHistoryFailures() = runTest {
        val store = ExportHistoryStore()
        val history = ExportedFileHistory("owner", store) {}
        val saved = sampleExport(1).copy(category = DownloadedFile.CATEGORY_LMS)
        assertFailsWith<CancellationException> { history.recordLmsExport(saved.copy(uri = "")) { true } }
        assertFailsWith<CancellationException> { history.recordLmsExport(saved) { false } }
        assertEquals(LmsDownloadResult.Failed, history.recordLmsExport(saved.copy(uri = "https://example.invalid")) { true })
        store.failWrite = true
        assertEquals(LmsDownloadResult.SavedWithoutRecord, history.recordLmsExport(saved) { true })
        assertTrue(history.records().isEmpty())
        store.failWrite = false
        assertEquals(LmsDownloadResult.Ok, history.recordLmsExport(saved) { true })
        assertEquals(saved, history.records().single())
    }

    @Test
    fun lateCompletionCannotRestoreClearedHistory() = runTest {
        val store = ExportHistoryStore()
        val history = ExportedFileHistory("account-a", store) {}
        history.record(sampleExport(1))
        ExportedFileHistory.clear(store)
        assertFailsWith<IllegalStateException> { history.record(sampleExport(2)) { false } }
        assertTrue(history.records().isEmpty())
        assertTrue(store.keys().isEmpty())
    }

    @Test
    fun recordsSurviveReopeningAndAreCappedAtTheNewest100() = runTest {
        val store = ExportHistoryStore()
        val history = ExportedFileHistory("account-a", store) {}
        repeat(101) { history.record(sampleExport(it)) }
        val updated = sampleExport(50).copy(name = "updated.pdf", savedAt = 200L)
        history.record(updated)

        val reopened = ExportedFileHistory("account-a", store) {}
        val records = reopened.records()
        assertEquals(100, records.size)
        assertEquals(updated, records.first())
        assertEquals(sampleExport(1), records.last())
        assertEquals(1, records.count { it.uri == updated.uri })
        assertFalse(reopened.contains(sampleExport(0).uri))
        assertTrue(reopened.contains(updated.uri))
    }

    @Test
    fun usesTheStoreSuppliedByTheCallerWithoutAddingAccountToTheKey() = runTest {
        val firstStore = ExportHistoryStore()
        val secondStore = ExportHistoryStore()
        val first = ExportedFileHistory("account-a", firstStore) {}
        val second = ExportedFileHistory("account-b", secondStore) {}
        first.record(sampleExport(1))
        second.record(sampleExport(2))

        assertEquals(listOf(sampleExport(1)), first.list())
        assertEquals(listOf(sampleExport(2)), second.list())
        assertEquals(firstStore.keys(), secondStore.keys())
        assertEquals(1, firstStore.keys().size)
        assertTrue(firstStore.keys().none { "account-a" in it })
    }

    @Test
    fun opensOnlyCurrentRecordsAndBatchRemovalWritesOnlyHistory() = runTest {
        val store = ExportHistoryStore()
        val opened = mutableListOf<String>()
        val history = ExportedFileHistory(null, store) { opened += it }
        val picker = sampleExport(1)
        val local = sampleExport(2).copy(uri = "file:///Downloads/sample.pdf")
        val provider = sampleExport(3).copy(uri = "content://example.provider/document/sample.pdf")
        val unrecorded = sampleExport(4)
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
        val history = ExportedFileHistory("account-a", ExportHistoryStore(), available = { it in readable }) {}
        val actual = sampleExport(1).copy(name = "Part_1.pdf", size = 25L,
            category = DownloadedFile.CATEGORY_LMS, lmsUploadName = "Part:1.pdf")
        val other = sampleExport(2).copy(name = "Part_1.pdf", size = 25L,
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
        val store = ExportHistoryStore()
        val history = ExportedFileHistory(null, store) { error("unrecorded URI opened") }
        val rejected = listOf(
            "https://example.invalid/report.pdf",
            "blob:https://example.invalid/123",
            "file://user:pass@docs/sample.pdf",
            "file://docs/sample.pdf?token=example",
            "content://example.provider/sample.pdf#token",
        )
        for (uri in rejected) {
            val record = sampleExport(1).copy(uri = uri)
            assertFailsWith<IllegalArgumentException> { history.record(record) }
            assertFalse(history.contains(uri))
            history.open(record)
        }
        assertTrue(store.keys().isEmpty())
    }

    @Test
    fun restoresValidRowsFromCorruptDataAndCanRecoverAnInvalidSnapshot() = runTest {
        val store = ExportHistoryStore()
        val history = ExportedFileHistory(null, store) {}
        history.record(sampleExport(1))
        val key = store.keys().single()
        val valid = AppJson.encodeToString(DownloadedFile.serializer(), sampleExport(1))
        val unsafe = AppJson.encodeToString(
            DownloadedFile.serializer(),
            sampleExport(2).copy(uri = "https://example.invalid/report.pdf"),
        )
        store.putString(key, "[$valid, $unsafe, null, {\"name\": []}]")
        assertEquals(listOf(sampleExport(1)), history.records())
        history.record(sampleExport(3))
        assertEquals(listOf(sampleExport(3), sampleExport(1)), history.records())
        assertFalse("example.invalid" in store.getString(key).orEmpty())

        store.putString(key, "[")
        assertTrue(history.records().isEmpty())
        history.record(sampleExport(4))
        assertEquals(listOf(sampleExport(4)), history.records())
    }

    @Test
    fun storageFailuresDoNotSilentlyOverwriteOrClaimSuccess() = runTest {
        val store = ExportHistoryStore()
        val history = ExportedFileHistory(null, store) {}
        history.record(sampleExport(1))
        store.failWrite = true
        assertFailsWith<IllegalStateException> { history.record(sampleExport(2)) }
        assertFailsWith<IllegalStateException> { history.delete(sampleExport(1)) }
        assertEquals(listOf(sampleExport(1)), history.records())

        store.failWrite = false
        store.failRead = true
        assertTrue(history.records().isEmpty())
        assertFailsWith<IllegalStateException> { history.record(sampleExport(2)) }
        store.failRead = false
        assertEquals(listOf(sampleExport(1)), history.records())
        history.record(sampleExport(2))
        assertEquals(listOf(sampleExport(2), sampleExport(1)), history.records())
    }

    @Test
    fun concurrentMutationsAcrossInstancesDoNotLoseUpdates() = runTest {
        val store = ExportHistoryStore()
        val first = ExportedFileHistory(null, store) {}
        val second = ExportedFileHistory(null, store) {}
        repeat(20) { first.record(sampleExport(it)) }

        val jobs = (0 until 60).map { index ->
            launch(Dispatchers.Default) {
                if (index < 20) first.delete(sampleExport(index)) else second.record(sampleExport(index))
            }
        }
        jobs.forEach { it.join() }
        assertEquals((59 downTo 20).map(::sampleExport), first.records())
    }
}

internal fun sampleExport(id: Int) = DownloadedFile(
    name = "sample-$id.pdf",
    mimeType = "application/pdf",
    uri = "file://docs/storage/Download/sample-$id.pdf",
    savedAt = id.toLong(),
    size = 10,
)

internal class ExportHistoryStore : KeyValueStore {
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
