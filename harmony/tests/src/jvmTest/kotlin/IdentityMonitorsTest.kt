package com.xjtu.toolbox.platform

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class IdentityMonitorsTest {
    private val locks = IdentityMonitors()

    @Test fun equalObjectsCanProceedIndependently() {
        val a = listOf(1)
        val b = listOf(1)
        assertEquals(a, b)
        assertNotSame(a, b)
        val executor = Executors.newSingleThreadExecutor()
        try {
            locks.withLock(a) {
                val result = executor.submit<Int> { locks.withLock(b) { locks.size } }
                assertEquals(2, result.get(5, TimeUnit.SECONDS))
            }
            assertEquals(0, locks.size)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun reentryAndExceptionsReleaseEvenKeysWithUnsafeEquality() {
        val key = object {
            override fun equals(other: Any?): Boolean = error("must not compare")
            override fun hashCode(): Int = error("must not hash")
        }
        assertFailsWith<IllegalArgumentException> {
            locks.withLock(key) {
                locks.withLock(key) { assertEquals(1, locks.size) }
                assertEquals(1, locks.size)
                throw IllegalArgumentException()
            }
        }
        assertEquals(0, locks.size)
    }

    @Test fun contendersNeverSplitTheSameMonitor() {
        val executor = Executors.newFixedThreadPool(4)
        val key = Any()
        var count = 0
        val start = CountDownLatch(1)
        try {
            val jobs = List(4) {
                executor.submit {
                    start.await()
                    repeat(2000) {
                        locks.withLock(key) {
                            val previous = count
                            Thread.yield()
                            count = previous + 1
                        }
                    }
                }
            }
            start.countDown()
            jobs.forEach { it.get(10, TimeUnit.SECONDS) }
            assertEquals(8000, count)
            assertEquals(0, locks.size)
        } finally {
            executor.shutdownNow()
        }
    }
}
