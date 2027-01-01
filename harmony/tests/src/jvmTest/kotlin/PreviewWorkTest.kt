package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.home.HomeScheduleStats
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.jiaocai1.Jiaocai1BookHandle
import com.xjtu.toolbox.jiaocai1.LocalPdfPolicy
import com.xjtu.toolbox.jiaocai1.LocalPdfPrefetch
import com.xjtu.toolbox.schedule.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.datetime.LocalDate
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class PreviewWorkTest {
    private class Cache : ScheduleCacheStore {
        var reads = 0
        var age = 0L
        val data = mutableMapOf<String, String>()
        override fun readJson(key: String, ttlMs: Long): String? {
            reads++
            return data[key]?.takeIf { age <= ttlMs }
        }
        override fun readJsonStale(key: String) = data[key]
        override fun writeJson(key: String, json: String) { data[key] = json }
        override fun dropJson(key: String) { data.remove(key) }
        override fun ageMsOfJson(key: String) = data[key]?.let { age }
    }

    @Test fun previewReadsOneFreshSnapshotAndFallsBackAcrossTermsAndAccounts() {
        val first = Cache()
        val second = Cache()
        val ttl = 7L * 86_400_000
        val stats = mapOf("schedule" to HomeStat("3 门课"))
        fun preview(cache: Cache): Map<String, HomeStat> {
            cache.reads = 0
            val snapshot = cache.readAs<Map<String, HomeStat>>(HOME_STATS_SNAPSHOT_KEY, ttl).orEmpty()
            return HomeScheduleStats.preview(snapshot, cache, LocalDate(2026, 4, 10))
        }
        for (cache in listOf(first, second)) ScheduleCache.writeCurrentTerm(cache, "2025-2026-2")
        first.writeAs(HOME_STATS_SNAPSHOT_KEY, stats)
        ScheduleCache.writeCurrentTerm(first, "2025-2026-2")
        assertEquals(stats, preview(first))
        assertEquals(1, first.reads)
        assertTrue(preview(second).isEmpty())
        assertEquals(7, second.reads)
        first.age = ttl + 1
        assertTrue(preview(first).isEmpty())
        assertEquals(7, first.reads)
        first.age = 0
        first.writeJson(HOME_STATS_SNAPSHOT_KEY, "{}")
        assertTrue(preview(first).isEmpty())
        assertEquals(7, first.reads)
        first.writeAs(HOME_STATS_SNAPSHOT_KEY, stats)
        ScheduleCache.writeCurrentTerm(first, "2026-2027-1")
        assertTrue(preview(first).isEmpty())
        assertEquals(7, first.reads)
    }

    @Test fun slidingWindowRetainsOnlyCompletedKeysAndRetriesFailures() = runTest {
        val window = LocalPdfPrefetch(this, centerFirst = true)
        val reads = mutableListOf<Int>()
        val a = LocalPdfPolicy.handle("local:0123456789abcdef", 40)
        val b = LocalPdfPolicy.handle("local:fedcba9876543210", 40)
        fun move(center: Int, book: Jiaocai1BookHandle = a, width: Int = 720, fail: Int = -1) {
            window.move(book, center, width, { 1L }) {
                reads.add(it)
                if (it == fail) null else byteArrayOf(1)
            }
            runCurrent()
        }
        for (center in 2..11) move(center)
        assertEquals(14, reads.size)
        assertEquals(listOf(2, 3, 1, 4, 0), reads.take(5))
        assertEquals((0..13).toSet(), reads.toSet())
        move(11)
        assertEquals(14, reads.size)
        move(11, width = 1080)
        move(11, book = b, fail = 10)
        move(11, book = b)
        assertEquals(25, reads.size)
        assertEquals(10, reads.last())
        window.forget(a.ssno)
        move(11, book = b)
        assertEquals(25, reads.size)
        window.forget(b.ssno)
        move(11, book = b)
        assertEquals(30, reads.size)
    }

    @Test fun cancelledPrefetchDoesNotRemoveItsReplacement() = runTest {
        val window = LocalPdfPrefetch(this, centerFirst = true)
        val book = LocalPdfPolicy.handle("local:0123456789abcdef", 1)
        val order = mutableListOf<Int>()
        window.move(book, 0, 720, { 1L }) { order.add(1); awaitCancellation() }
        runCurrent()
        window.forget(book.ssno)
        window.move(book, 0, 720, { 1L }) { order.add(2); byteArrayOf(1) }
        runCurrent()
        window.move(book, 0, 720, { 1L }) { order.add(3); byteArrayOf(1) }
        runCurrent()
        assertEquals(listOf(1, 2), order)
    }

    @Test fun evictDuringMetadataReadCancelsStalePrefetch() = runTest {
        val book = LocalPdfPolicy.handle("local:0123456789abcdef", 1)
        val window = LocalPdfPrefetch(this, centerFirst = true)
        var reads = 0
        var cancelled = false
        window.move(book, 0, 720, { null }) { reads++; byteArrayOf(1) }
        runCurrent()
        window.move(book, 0, 720, {
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }) { reads++; byteArrayOf(2) }
        runCurrent()
        window.forget(book.ssno)
        runCurrent()
        assertTrue(cancelled)
        assertEquals(1, reads)
        window.move(book, 0, 720, { 1L }) { reads++; byteArrayOf(3) }
        runCurrent()
        assertEquals(2, reads)
    }
}
