package com.xjtu.toolbox.jiaocai1

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LocalPdfPrefetchTest {
    private val book = LocalPdfPolicy.handle("local:0123456789abcdef", 14)

    @Test
    fun tenSettledWindowsFetchFourteenPagesAndRetainNoImageBytes() = runTest {
        val cache = mutableMapOf<Int, ByteArray>()
        var reads = 0
        var bytesRead = 0
        val prefetch = LocalPdfPrefetch(CoroutineScope(coroutineContext + SupervisorJob()))
        for (center in 2..11) {
            prefetch.move(book, center, 1440, { cache[it]?.size?.toLong() }) { index ->
                reads++
                cache.getOrPut(index) { ByteArray(1024) }.also { bytesRead += it.size }
            }
            advanceUntilIdle()
        }
        assertEquals(14, reads)
        assertEquals(14 * 1024, bytesRead)
        assertEquals(book.pages.indices.toSet(), cache.keys)
        prefetch.close()
    }

    @Test
    fun failedDeletedAndTruncatedPagesRetryAndBookAndWidthAreIndependent() = runTest {
        val cache = mutableMapOf<Int, Long>()
        val fetched = mutableListOf<Int>()
        val prefetch = LocalPdfPrefetch(CoroutineScope(coroutineContext + SupervisorJob()))
        fun request(handle: Jiaocai1BookHandle = book, width: Int = 1440) {
            prefetch.move(handle, 0, width, { cache[it] }) { index ->
                fetched += index
                if (fetched.size == 1) return@move null
                cache[index] = 16L
                ByteArray(16)
            }
            advanceUntilIdle()
        }
        request()
        request()
        assertEquals(listOf(0, 1, 2, 0), fetched)
        cache.remove(1)
        cache[2] = 4
        request()
        assertEquals(listOf(1, 2), fetched.drop(4))
        request(width = 400)
        request(LocalPdfPolicy.handle("local:fedcba9876543210", 14), width = 400)
        assertEquals(listOf(0, 1, 2, 0, 1, 2), fetched.drop(6))
        prefetch.close()
    }

    @Test
    fun metadataFailureReloadsOnlyTheAffectedPageAndCancellationStopsItsRead() = runTest {
        val owner = SupervisorJob()
        val prefetch = LocalPdfPrefetch(CoroutineScope(coroutineContext + owner))
        val fetched = mutableListOf<Int>()
        prefetch.move(book, 0, 1440, { null }) { ByteArray(16) }
        advanceUntilIdle()

        prefetch.move(book, 0, 1440, cachedSize = { index ->
            when (index) {
                0 -> throw IOException("metadata unavailable")
                1 -> throw CancellationException("cancelled")
                else -> 16L
            }
        }) { index ->
            fetched += index
            ByteArray(16)
        }
        val jobs = owner.children.toList()
        advanceUntilIdle()
        assertEquals(listOf(0), fetched)
        assertEquals(1, jobs.count { it.isCancelled })
        prefetch.close()
    }

    @Test
    fun activePagesAreSharedAndLeavingTheWindowCancelsExceptForAndroidCover() = runTest {
        val prefetch = LocalPdfPrefetch(CoroutineScope(coroutineContext + SupervisorJob()), keepFirstPage = true)
        val started = mutableListOf<Int>()
        val cancelled = mutableSetOf<Int>()
        fun request(center: Int) {
            prefetch.move(book, center, 1440, { null }) {
                started += it
                try { awaitCancellation() } finally { cancelled += it }
            }
            runCurrent()
        }
        request(0)
        request(0)
        assertEquals(listOf(0, 1, 2), started)
        request(13)
        assertEquals(setOf(1, 2), cancelled)
        prefetch.close()
        runCurrent()
        assertEquals(setOf(0, 1, 2, 11, 12, 13), cancelled)
    }

    @Test
    fun cacheReaderRejectsMissingOrTruncatedJpegMarkers() {
        val bytes = byteArrayOf(-1, -40, 0, 0, -1, -39)
        assertTrue(LocalPdfPolicy.hasJpegMarkers(bytes))
        assertFalse(LocalPdfPolicy.hasJpegMarkers(byteArrayOf()))
        assertFalse(LocalPdfPolicy.hasJpegMarkers(bytes.copyOf(5)))
        assertFalse(LocalPdfPolicy.hasJpegMarkers("not jpeg".encodeToByteArray()))
    }
}
