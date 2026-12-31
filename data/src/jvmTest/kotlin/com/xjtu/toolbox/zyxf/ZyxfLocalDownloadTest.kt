package com.xjtu.toolbox.zyxf

import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ZyxfLocalDownloadTest {
    private val entry = ZyxfApi.Entry(id = 42, name = "讲义.pdf", isFolder = false, sizeBytes = 2048)
    private val legacy = ZyxfLocalFile(null, entry.name, entry.sizeBytes, "legacy")

    @Test
    fun looksUpByIdAndDropsAReferenceThatFailsToOpen() = runBlocking {
        val viewModel = ZyxfBrowseViewModel(object : JvmZyxfBrowseHost() {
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
        val viewModel = ZyxfBrowseViewModel(object : JvmZyxfBrowseHost() {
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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aThrowingSaverDoesNotBlockRetryOrShareAnExistingReference() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            val attempts = AtomicInteger()
            val shares = AtomicInteger()
            val viewModel = ZyxfBrowseViewModel(object : JvmZyxfBrowseHost() {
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
