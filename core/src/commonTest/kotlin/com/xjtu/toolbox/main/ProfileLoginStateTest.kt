package com.xjtu.toolbox.main

import com.xjtu.toolbox.account.ProfileLoginState
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ProfileLoginStateTest {
    @Test fun doubleTapOnlyStartsOneOperationAndWarmupSeesCommittedProgress() = runTest {
        val state = ProfileLoginState()
        val gate = CompletableDeferred<Unit>()
        var starts = 0
        var successes = 0
        fun submit(enabled: Boolean) = state.submit(this, enabled, { false }, {
            assertFalse(state.busy)
            assertEquals(1f, state.progress)
            successes++
        }) { starts++; gate.await() }
        submit(false)
        assertEquals(0, starts)
        submit(true)
        submit(true)
        assertTrue(state.busy)
        assertEquals(1, starts)
        gate.complete(Unit)
        yield()
        assertEquals(1, successes)
    }

    @Test fun rejectedPasswordAndCancelledRetryLeaveNoBusyOrStaleError() = runTest {
        val state = ProfileLoginState()
        state.submit(this, true, { true }) { error("synthetic") }
        assertEquals("学号或密码错误，请检查后再试", state.error)
        val owner = CoroutineScope(coroutineContext + Job(coroutineContext.job))
        state.submit(owner, true, { false }, { fail("cancelled") }) { awaitCancellation() }
        assertNull(state.error)
        owner.coroutineContext.job.cancelAndJoin()
        assertFalse(state.busy)
        assertNull(state.error)
        state.submit(this, true, { false }) { }
        assertEquals(1f, state.progress)
    }
}
