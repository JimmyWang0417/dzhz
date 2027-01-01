package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.PublicImageLoads
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class FrameWorkTest {
    @Test fun continuousNumbersShareFramesButTriggersSplitThem() {
        val writes = mutableListOf<Map<String, Float>>()
        val first = FrameInputs { writes.add(it.toMap()) }
        val second = FrameInputs { writes.add(it.toMap()) }
        repeat(600) {
            assertTrue(first.number("x", it.toFloat()))
            assertFalse(first.number("y", -it.toFloat()))
            assertFalse(first.number("voice", 1f))
            first.flush()
        }
        assertEquals(600, writes.size)
        assertEquals(1800, writes.sumOf { it.size })
        first.number("x", 1f)
        second.number("x", 3f)
        first.number("x", 2f)
        first.number("x", Float.NaN)
        first.flush()
        first.flush()
        second.flush()
        assertEquals(listOf(2f, 3f), writes.takeLast(2).map { it["x"] })
    }

    @Test fun failedNativeFrameCopyReleasesTheSlot() {
        val slot = FrameSlot()
        assertFailsWith<IllegalStateException> { slot.offer { error("copy failed") } }
        var sent = false
        slot.offer { sent = true; true }
        assertTrue(sent)
    }

    @Test fun onlyOneFrameCopiesWhileRecognitionIsBusy() {
        val slot = FrameSlot()
        var copies = 0
        repeat(300) {
            repeat(3) { slot.offer { copies++; true } }
            slot.consumed()
        }
        assertEquals(300, copies)
        slot.offer { false }
        slot.offer { copies++; true }
        assertEquals(301, copies)
    }

    @Test fun samePublicImageSharesNetworkAndOnlyMatchesIdenticalVariants() = runTest {
        val images = PublicImageLoads<Int>()
        var downloads = 0
        var decodes = 0
        val load: suspend (String) -> ByteArray? = { downloads++; delay(10); byteArrayOf(1) }
        fun read(variant: String) = async {
            images.read("public", variant, load) { ++decodes }
        }
        val first = read("720:crop:default")
        val others = List(10) { read("720:crop:default") }
        val fit = read("720:fit:default")
        val wide = read("1080:crop:default")
        val color = read("720:crop:wide")
        runCurrent()
        first.cancel()
        assertEquals(1, others.awaitAll().distinct().size)
        awaitAll(fit, wide, color)
        assertEquals(1, downloads)
        assertEquals(4, decodes)
        read("720:crop:default").await()
        assertEquals(2, downloads)
    }

    @Test fun lastReaderCancelsTransferAndFailureAllowsRetry() = runTest {
        val images = PublicImageLoads<Int>()
        var aborted = false
        val request = launch {
            images.read("public", "a", {
                try { awaitCancellation() } finally { aborted = true }
            }) { 0 }
        }
        runCurrent()
        request.cancelAndJoin()
        runCurrent()
        assertTrue(aborted)
        assertNull(images.read("public", "a", { null }) { 0 })
        assertEquals(1, images.read("public", "a", { byteArrayOf(1) }) { it.size })
    }
}
