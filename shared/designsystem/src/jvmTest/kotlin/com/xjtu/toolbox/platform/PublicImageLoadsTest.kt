package com.xjtu.toolbox.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PublicImageLoadsTest {
    @Test fun sharesOnlyWithinOneLoaderAndVariant() = runTest {
        val queue = PublicImageLoads<Int>(maxConcurrent = 1)
        var downloads = 0
        var decodes = 0
        val load: suspend (String) -> ByteArray? = { downloads++; delay(10); byteArrayOf(1) }
        fun read(variant: String) = async { queue.read("u", variant, load) { decodes++; it.size } }
        val first = read("small")
        val second = read("small")
        val large = read("large")
        val separate = async { queue.read("u", "small", { byteArrayOf(2, 3) }) { it.size } }
        runCurrent()
        first.cancelAndJoin()
        assertEquals(1, second.await())
        assertEquals(1, large.await())
        assertEquals(2, separate.await())
        assertEquals(1, downloads)
        assertEquals(2, decodes)
    }

    @Test fun completedFailureIsNotReusedByAnImmediateRetry() = runTest {
        val queue = PublicImageLoads<Int>()
        var attempts = 0
        val load: suspend (String) -> ByteArray? = {
            if (++attempts == 1) error("temporary")
            byteArrayOf(1)
        }
        suspend fun read() = queue.read("u", "a", load) { it.size }
        val retry = async {
            assertFailsWith<IllegalStateException> { read() }
            read()
        }
        val otherReader = async { assertFailsWith<IllegalStateException> { read() } }
        assertEquals(1, retry.await())
        otherReader.await()
        assertEquals(2, attempts)
    }

    @Test fun boundedWorkReleasesItsSlotOnLastCancellation() = runTest {
        val queue = PublicImageLoads<Int>(maxConcurrent = 1)
        val stopped = CompletableDeferred<Unit>()
        val first = async {
            queue.read("one", "a", { try { awaitCancellation() } finally { stopped.complete(Unit) } }) { 0 }
        }
        runCurrent()
        var active = 0
        var peak = 0
        val others = List(4) { index ->
            async {
                queue.read("$index", "a", {
                    peak = maxOf(peak, ++active)
                    delay(1)
                    active--
                    byteArrayOf(1)
                }) { it.size }
            }
        }
        runCurrent()
        assertEquals(0, active)
        first.cancelAndJoin()
        runCurrent()
        assertTrue(stopped.isCompleted)
        assertEquals(listOf(1, 1, 1, 1), others.awaitAll())
        assertEquals(1, peak)
    }
}
