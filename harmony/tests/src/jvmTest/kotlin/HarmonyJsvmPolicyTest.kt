package com.xjtu.toolbox.harmony

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HarmonyJsvmPolicyTest {
    @Test
    fun defaultLimitsAreBoundedAndValid() {
        val limits = HarmonyJsvmPolicy.Limits()
        assertEquals(32L * 1024L * 1024L, limits.maxOldGenerationBytes)
        assertEquals(4L * 1024L * 1024L, limits.maxYoungGenerationBytes)
        assertEquals(36L * 1024L * 1024L, limits.totalHeapCapBytes)
        assertEquals(200L, limits.timeoutMs)
        assertFailsWith<IllegalArgumentException> {
            HarmonyJsvmPolicy.Limits(maxOldGenerationBytes = HarmonyJsvmPolicy.HARD_MAX_HEAP_BYTES + 1)
        }
        assertFailsWith<IllegalArgumentException> {
            HarmonyJsvmPolicy.Limits(maxOldGenerationBytes = 1024L, maxYoungGenerationBytes = 2048L)
        }
        assertFailsWith<IllegalArgumentException> {
            HarmonyJsvmPolicy.Limits(timeoutMs = 0L)
        }
        assertFailsWith<IllegalArgumentException> {
            HarmonyJsvmPolicy.Limits(timeoutMs = HarmonyJsvmPolicy.MAX_TIMEOUT_MS + 1)
        }
    }

    @Test
    fun heapCheckTriggersPressureAndLimitExceeded() {
        val limits = HarmonyJsvmPolicy.Limits(
            maxOldGenerationBytes = 8_000_000L,
            maxYoungGenerationBytes = 2_000_000L,
            initialOldGenerationBytes = 1_000_000L,
            initialYoungGenerationBytes = 500_000L,
        )
        assertEquals(
            HarmonyJsvmPolicy.MemoryVerdict.OK,
            HarmonyJsvmPolicy.checkMemory(
                HarmonyJsvmPolicy.HeapSnapshot(
                    usedHeapBytes = 7_999_999L,
                    totalHeapBytes = 8_000_000L,
                    heapSizeLimitBytes = 10_000_000L,
                    externalMemoryBytes = 0L,
                ),
                limits,
            ),
        )
        assertEquals(
            HarmonyJsvmPolicy.MemoryVerdict.PRESSURE,
            HarmonyJsvmPolicy.checkMemory(
                HarmonyJsvmPolicy.HeapSnapshot(
                    usedHeapBytes = 7_000_000L,
                    totalHeapBytes = 8_000_000L,
                    heapSizeLimitBytes = 10_000_000L,
                    externalMemoryBytes = 1_000_000L,
                ),
                limits,
            ),
        )
        assertEquals(
            HarmonyJsvmPolicy.MemoryVerdict.LIMIT_EXCEEDED,
            HarmonyJsvmPolicy.checkMemory(
                HarmonyJsvmPolicy.HeapSnapshot(
                    usedHeapBytes = 9_500_000L,
                    totalHeapBytes = 10_000_000L,
                    heapSizeLimitBytes = 10_000_000L,
                    externalMemoryBytes = 500_000L,
                ),
                limits,
            ),
        )
    }

    @Test
    fun timeoutEnforcementDetectsDeadlineAndClockRollback() {
        assertFalse(HarmonyJsvmPolicy.isTimedOut(startMs = 1_000L, nowMs = 1_199L, timeoutMs = 200L))
        assertTrue(HarmonyJsvmPolicy.isTimedOut(startMs = 1_000L, nowMs = 1_200L, timeoutMs = 200L))
        assertTrue(HarmonyJsvmPolicy.isTimedOut(startMs = 1_000L, nowMs = 999L, timeoutMs = 200L))
    }

    @Test
    fun scriptValidationBlocksDisposedEmptyAndOversizedInputs() {
        val limits = HarmonyJsvmPolicy.Limits(maxScriptBytes = 16)
        assertEquals(
            HarmonyJsvmPolicy.EvalVerdict.ENGINE_DISPOSED,
            HarmonyJsvmPolicy.validateScript("1+1", disposed = true, limits = limits),
        )
        assertEquals(
            HarmonyJsvmPolicy.EvalVerdict.SCRIPT_EMPTY,
            HarmonyJsvmPolicy.validateScript("", disposed = false, limits = limits),
        )
        assertEquals(
            HarmonyJsvmPolicy.EvalVerdict.SCRIPT_TOO_LARGE,
            HarmonyJsvmPolicy.validateScript("x".repeat(17), disposed = false, limits = limits),
        )
        assertEquals(
            HarmonyJsvmPolicy.EvalVerdict.OK,
            HarmonyJsvmPolicy.validateScript("x".repeat(16), disposed = false, limits = limits),
        )
    }

    @Test
    fun lockdownBootstrapCoversEvalFunctionAndWebAssembly() {
        val js = HarmonyJsvmPolicy.LOCKDOWN_BOOTSTRAP_JS
        assertTrue("'use strict';" in js)
        for (symbol in HarmonyJsvmPolicy.LOCKED_GLOBALS) {
            assertTrue("'$symbol'" in js, "Missing lockdown for $symbol")
        }
        assertTrue("writable: false" in js)
        assertTrue("configurable: false" in js)
        assertTrue("Object.freeze" in js)
    }

    @Test
    fun lifecycleDisposeIsDeterministicAndIdempotentEvenOnFailure() {
        val tracker = HarmonyJsvmPolicy.LifecycleTracker()
        val calls = mutableListOf<String>()
        assertFailsWith<IllegalStateException> {
            tracker.disposeOnce(
                closeEnvScope = { calls += "closeEnvScope"; error("scope boom") },
                destroyEnv = { calls += "destroyEnv" },
                closeVmScope = { calls += "closeVmScope" },
                destroyVm = { calls += "destroyVm" },
            )
        }
        assertTrue(tracker.disposed)
        assertEquals(
            listOf("closeEnvScope", "destroyEnv", "closeVmScope", "destroyVm"),
            calls,
        )
        // Second dispose is a complete no-op.
        tracker.disposeOnce(
            closeEnvScope = { calls += "again" },
            destroyEnv = { calls += "again" },
            closeVmScope = { calls += "again" },
            destroyVm = { calls += "again" },
        )
        assertEquals(4, calls.size)
    }
}
