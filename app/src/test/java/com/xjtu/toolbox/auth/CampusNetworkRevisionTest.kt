package com.xjtu.toolbox.auth

import android.app.Application
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CampusNetworkRevisionTest {
    private val direct = CampusProbe.Verdict(true, strong = true, why = "direct")
    private val weak = CampusProbe.Verdict(false, strong = false, why = "weak")

    @Test
    fun statusCallbackDuringProbeKeepsDefaultSwitchUntilSuccessfulResult() = runTest {
        var calls = 0
        val started = CompletableDeferred<Unit>()
        val state = AppLoginState {
            when (++calls) {
                1 -> {
                    started.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
                2 -> weak
                else -> direct
            }
        }
        state.isOnCampus = true
        state.noteNetworkChange(online = true, switched = true, routeChanged = false)
        val job = launch { state.onNetworkChanged() }
        started.await()
        state.noteNetworkChange(online = true, switched = false, routeChanged = false)
        job.cancelAndJoin()
        assertTrue(state.onNetworkChanged())
        assertEquals(false, state.isOnCampus)
        assertEquals(2, calls)
    }

    @Test
    fun routeChangeInvalidatesIndependentRestoreAndCacheBeforeDebounce() = runTest {
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<CampusProbe.Verdict>()
        var calls = 0
        val state = AppLoginState {
            if (++calls == 1) {
                started.complete(Unit)
                result.await()
            } else direct
        }
        val restore = launch { state.ensureCampusDetected() }
        started.await()
        state.noteNetworkChange(online = true, switched = false, routeChanged = true)
        result.complete(weak)
        restore.join()
        assertNull(state.isOnCampus)

        state.ensureCampusDetected()
        state.ensureCampusDetected()
        assertEquals(true, state.isOnCampus)
        assertEquals(2, calls)
        state.noteNetworkChange(online = true, switched = false, routeChanged = true)
        state.ensureCampusDetected()
        assertEquals(3, calls)
    }

    @Test
    fun disconnectDiscardsLateVerdictAndReconnectStillRechecksWeakRouteChange() = runTest {
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<CampusProbe.Verdict>()
        var calls = 0
        val state = AppLoginState {
            when (++calls) {
                1 -> {
                    started.complete(Unit)
                    result.await()
                }
                2 -> weak
                else -> direct
            }
        }
        state.isOnCampus = true
        val request = launch { state.ensureCampusDetected() }
        started.await()
        state.noteNetworkChange(online = false, switched = false, routeChanged = false)
        result.complete(weak.copy(strong = true))
        request.join()
        assertEquals(true, state.isOnCampus)
        assertFalse(state.onNetworkChanged())
        assertEquals(1, calls)

        state.noteNetworkChange(online = true, switched = false, routeChanged = true)
        assertFalse(state.onNetworkChanged())
        assertEquals(true, state.isOnCampus)
        assertEquals(3, calls)
    }
}
