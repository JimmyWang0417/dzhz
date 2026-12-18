package com.xjtu.toolbox.social

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MobileMatchScannerTest {
    private val code = MatchScanOutcome("sample")
    private val empty = MatchScanOutcome()

    @Test fun pickerCannotReplaceOpenCamera() = runTest {
        val pending = CompletableDeferred<MatchScanOutcome>()
        val scanner = MobileMatchScanner({ true }, { pending.await() }, { error("unexpected picker") })
        val result = async(start = CoroutineStart.UNDISPATCHED) { scanner.scan() }
        assertEquals(empty, scanner.fromImage())
        pending.complete(code)
        assertEquals(code, result.await())
    }

    @Test fun leaveAndReturnRejectsPendingImage() = runTest {
        val pending = CompletableDeferred<MatchScanOutcome>()
        val scanner = MobileMatchScanner({ true }, { code }, { pending.await() })
        val result = async(start = CoroutineStart.UNDISPATCHED) { scanner.fromImage() }
        scanner.invalidate()
        pending.complete(code)
        assertEquals(empty, result.await())
        assertEquals(code, scanner.scan())
    }

    @Test fun changedAccountRejectsCameraAndPreventsNewPicker() = runTest {
        var current = true
        val scanner = MobileMatchScanner({ current }, { current = false; code }, { error("unexpected picker") })
        assertEquals(empty, scanner.scan())
        assertEquals(empty, scanner.fromImage())
    }

    @Test fun cancellationReleasesCamera() = runTest {
        val scanner = MobileMatchScanner({ true }, { kotlinx.coroutines.awaitCancellation() }, { code })
        async(start = CoroutineStart.UNDISPATCHED) { scanner.scan() }.cancelAndJoin()
        assertEquals(code, scanner.fromImage())
    }

    @Test fun failureReleasesPicker() = runTest {
        val scanner = MobileMatchScanner({ true }, { code }, { error("picker") })
        assertFailsWith<IllegalStateException> { scanner.fromImage() }
        assertEquals(code, scanner.scan())
    }
}
