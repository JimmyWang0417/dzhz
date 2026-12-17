package com.xjtu.toolbox.zyxf

import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ZyxfLocalDownloadTest {
    private val entry = ZyxfApi.Entry(id = 42, name = "讲义.pdf", isFolder = false, sizeBytes = 2048)
    private val legacy = ZyxfLocalFile(null, entry.name, entry.sizeBytes, "legacy")

    @Test
    fun looksUpByIdAndDropsAReferenceThatFailsToOpen() = runBlocking {
        val viewModel = ZyxfBrowseViewModel(object : ZyxfBrowseHost {
            override val saver: ZyxfSaver get() = error("Download must not start")
            override val share = null
            override fun downloadedFiles() = listOf(
                ZyxfLocalFile(42, "讲义 (1).pdf", entry.sizeBytes, "unavailable"),
                ZyxfLocalFile(43, entry.name, entry.sizeBytes, "other"),
                legacy,
                legacy.copy(ref = "duplicate"),
            )
        })

        viewModel.refreshDownloadedFiles()
        assertNull(viewModel.downloadLocation(entry.copy(id = 44)))
        assertEquals("unavailable", viewModel.downloadLocation(entry))
        assertEquals(ZyxfLocalOpenResult.FAILED, viewModel.openDownloaded(entry))
        assertNull(viewModel.downloadLocation(entry))
        assertEquals("other", viewModel.downloadLocation(entry.copy(id = 43)))
    }

    @Test
    fun keepsLocationsAfterFailedScanAndNeverOpensAnUnverifiedLegacyFile() = runBlocking {
        val verified = ZyxfLocalFile(entry.id, "讲义 (1).pdf", entry.sizeBytes, "verified")
        var scan: List<ZyxfLocalFile>? = listOf(verified, legacy)
        val viewModel = ZyxfBrowseViewModel(object : ZyxfBrowseHost {
            override val saver: ZyxfSaver get() = error("Download must not start")
            override val share = null
            override fun downloadedFiles() = scan
            override fun openDownloaded(ref: String): Boolean {
                assertEquals(verified.ref, ref)
                return false
            }
        })
        val legacyEntry = entry.copy(id = 43)

        viewModel.refreshDownloadedFiles()
        scan = null
        viewModel.refreshDownloadedFiles()
        assertEquals(verified.ref, viewModel.downloadLocation(entry))
        assertEquals(legacy.ref, viewModel.downloadLocation(legacyEntry))
        assertEquals(ZyxfLocalOpenResult.NO_VERIFIED_COPY, viewModel.openDownloaded(legacyEntry))
        assertEquals(ZyxfLocalOpenResult.FAILED, viewModel.openDownloaded(entry))
        assertEquals(legacy.ref, viewModel.downloadLocation(entry))

        scan = emptyList()
        viewModel.refreshDownloadedFiles()
        assertNull(viewModel.downloadLocation(entry))
        assertNull(viewModel.downloadLocation(legacyEntry))
    }

    @Test
    fun waitsForTheRealResultAndIgnoresADuplicateOpen() = runBlocking {
        val host = AwaitingOpenHost(ZyxfLocalFile(entry.id, entry.name, entry.sizeBytes, "selected"))
        val viewModel = ZyxfBrowseViewModel(host)
        viewModel.refreshDownloadedFiles()

        val opening = async(start = CoroutineStart.UNDISPATCHED) { viewModel.openDownloaded(entry) }
        assertFalse(opening.isCompleted)
        assertTrue(viewModel.isOpeningDownloaded(entry))
        val duplicate = async(start = CoroutineStart.UNDISPATCHED) { viewModel.openDownloaded(entry) }
        assertTrue(duplicate.isCompleted)
        assertEquals(ZyxfLocalOpenResult.IGNORED, duplicate.await())
        assertEquals(1, host.opens)

        host.result.complete(true)
        assertEquals(ZyxfLocalOpenResult.OPENED, opening.await())
        assertEquals("selected", viewModel.downloadLocation(entry))

        host.result = CompletableDeferred()
        val failing = async(start = CoroutineStart.UNDISPATCHED) { viewModel.openDownloaded(entry) }
        assertEquals("selected", viewModel.downloadLocation(entry))
        host.result.complete(false)
        assertEquals(ZyxfLocalOpenResult.FAILED, failing.await())
        assertNull(viewModel.downloadLocation(entry))
        assertFalse(viewModel.isOpeningDownloaded(entry))
    }

    @Test
    fun cancellationKeepsTheReferenceAndAllowsAnotherOpen() = runBlocking {
        val host = AwaitingOpenHost(ZyxfLocalFile(entry.id, entry.name, entry.sizeBytes, "selected"))
        val viewModel = ZyxfBrowseViewModel(host)
        viewModel.refreshDownloadedFiles()

        val opening = async(start = CoroutineStart.UNDISPATCHED) { viewModel.openDownloaded(entry) }
        opening.cancelAndJoin()
        assertTrue(opening.isCancelled)
        assertFalse(viewModel.isOpeningDownloaded(entry))
        assertEquals("selected", viewModel.downloadLocation(entry))

        host.result.complete(true)
        assertEquals(ZyxfLocalOpenResult.OPENED, viewModel.openDownloaded(entry))
        assertEquals(2, host.opens)
    }

    @Test
    fun aFailureArrivingAfterAccountSwitchCannotRequestAnotherDownload() = runBlocking {
        val host = AwaitingOpenHost(ZyxfLocalFile(entry.id, entry.name, entry.sizeBytes, "selected"))
        val viewModel = ZyxfBrowseViewModel(host)
        viewModel.refreshDownloadedFiles()

        val opening = async(start = CoroutineStart.UNDISPATCHED) { viewModel.openDownloaded(entry) }
        host.current = false
        host.result.complete(false)
        assertEquals(ZyxfLocalOpenResult.IGNORED, opening.await())
        assertEquals("selected", viewModel.downloadLocation(entry))
        assertFalse(viewModel.isOpeningDownloaded(entry))
        assertEquals(ZyxfLocalOpenResult.IGNORED, viewModel.openDownloaded(entry))
        assertEquals(1, host.opens)
    }

    private class AwaitingOpenHost(private val file: ZyxfLocalFile) : ZyxfBrowseHost {
        var result = CompletableDeferred<Boolean>()
        var current = true
        var opens = 0
            private set

        override val saver: ZyxfSaver get() = error("Download must not start")
        override val share = null
        override fun downloadedFiles() = listOf(file)
        override fun isCurrent() = current
        override fun openDownloaded(ref: String): Boolean = error("Must await the host result")

        override suspend fun awaitOpenDownloaded(ref: String): Boolean {
            assertEquals(file.ref, ref)
            opens++
            return result.await()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aThrowingSaverDoesNotBlockRetryOrShareAnExistingReference() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val attempts = AtomicInteger()
            val shares = AtomicInteger()
            val viewModel = ZyxfBrowseViewModel(object : ZyxfBrowseHost {
                override val saver: ZyxfSaver
                    get() {
                        attempts.incrementAndGet()
                        throw IOException("Could not create saver")
                    }
                override val share: (ZyxfApi.Entry, String) -> Unit = { _, _ -> shares.incrementAndGet() }
                override fun downloadedFiles() = listOf(legacy)
            })
            viewModel.refreshDownloadedFiles()

            viewModel.share(entry)
            withTimeout(10_000) { viewModel.viewModelScope.coroutineContext.job.children.toList().joinAll() }
            assertEquals(ZYXF_DOWNLOAD_FAILED, viewModel.stateFor(entry))
            assertEquals(1, attempts.get())
            assertEquals(0, shares.get())
            assertEquals("legacy", viewModel.downloadLocation(entry))

            viewModel.download(entry)
            withTimeout(10_000) { viewModel.viewModelScope.coroutineContext.job.children.toList().joinAll() }
            assertEquals(ZYXF_DOWNLOAD_FAILED, viewModel.stateFor(entry))
            assertEquals(2, attempts.get())
        } finally {
            Dispatchers.resetMain()
        }
    }
}
