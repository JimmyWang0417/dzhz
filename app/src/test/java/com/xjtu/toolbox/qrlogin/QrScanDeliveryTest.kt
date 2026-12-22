package com.xjtu.toolbox.qrlogin

import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrScanDeliveryTest {
    private val queued = mutableListOf<Runnable>()
    private val main = Executor { queued.add(it) }

    @Test fun disposalWhileDecodingPreventsEnqueue() {
        val delivery = QrScanDelivery()
        delivery.close()
        delivery.deliver(main) { error("released") }
        assertFalse(delivery.scanning)
        assertTrue(queued.isEmpty())
    }

    @Test fun reopeningDoesNotReviveThePreviousQueuedResult() {
        val old = QrScanDelivery()
        old.deliver(main) { error("old camera") }
        old.close()
        val current = QrScanDelivery()
        var count = 0
        current.deliver(main) { count++ }
        queued.forEach { it.run() }
        assertEquals(1, count)
    }

    @Test fun firstFrameWinsAndLaterFramesAreIgnored() {
        val delivery = QrScanDelivery()
        assertTrue(delivery.scanning)
        var count = 0
        delivery.deliver(main) { count++ }
        assertFalse(delivery.scanning)
        delivery.deliver(main) { error("duplicate") }
        queued.single().run()
        delivery.deliver(main) { error("already delivered") }
        assertEquals(1, queued.size)
        assertEquals(1, count)
    }
}
