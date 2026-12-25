package com.xjtu.toolbox.media

import com.xjtu.toolbox.lms.LmsAttachmentState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class LmsAttachmentStateTest {
    @Test fun attachmentChecksTheCurrentVersionAndReleasesMissingFilesForRetry() = runTest {
        var available = true
        val opened = mutableListOf<String>()
        val history = ExportedFileHistory("A", ExportHistoryStore(), available = { available }) { opened += it }
        val original = sampleExport(1).copy(category = DownloadedFile.CATEGORY_LMS, lmsUploadName = "课程:资料.pdf")
        val state = LmsAttachmentState(history, "课程:资料.pdf", original.size)
        assertFalse(state.ready)
        state.refresh()
        assertTrue(state.ready)
        assertFalse(state.saved)
        history.record(original)
        state.refresh()
        assertTrue(state.saved)
        assertTrue(state.open())
        val updated = LmsAttachmentState(history, "课程:资料.pdf", original.size + 1)
        updated.refresh()
        assertFalse(updated.saved)
        available = false
        assertFalse(state.open())
        assertFalse(state.saved)
        available = true
        val replacement = sampleExport(2).copy(category = DownloadedFile.CATEGORY_LMS, lmsUploadName = original.lmsUploadName)
        history.record(replacement)
        state.refresh()
        assertTrue(state.open())
        assertEquals(listOf(original.uri, replacement.uri), opened)
    }

    @Test fun attachmentSwitchDuringOpenCannotHandOffAnOldRecord() = runTest {
        val history = ExportedFileHistory("A", ExportHistoryStore()) { error("stale file opened") }
        val stored = sampleExport(1).copy(category = DownloadedFile.CATEGORY_LMS)
        history.record(stored)
        var switch = false
        val changing = object : DownloadedFilesHost by history {
            override var accountId: String? = "A"
            override suspend fun findDownloaded(name: String, size: Long): DownloadedFile? =
                history.findDownloaded(name, size).also { if (switch) accountId = "B" }
        }
        val state = LmsAttachmentState(changing, stored.name, stored.size)
        state.refresh()
        assertTrue(state.saved)
        switch = true
        assertFailsWith<CancellationException> { state.open() }
    }
}
