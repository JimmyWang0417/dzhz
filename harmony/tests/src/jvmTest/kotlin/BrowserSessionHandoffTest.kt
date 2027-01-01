package com.xjtu.toolbox.account

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class BrowserSessionHandoffTest {
    private val url = "https://example.test/start"

    private val fixture = checkNotNull(BrowserCookieInstall.forIssuer("https://login.xjtu.edu.cn/cas/login", "TGC=synthetic"))

    @Test fun requestIsBoundToOneExactNavigation() = runTest {
        val handoff = BrowserSessionHandoff(url, { true }) { listOf(fixture) }
        assertEquals(listOf(fixture), handoff.consume(url))
        assertTrue(handoff.consume(url).isEmpty())
        var calls = 0
        val wrong = BrowserSessionHandoff(url, { true }) { calls++; listOf(fixture) }
        assertTrue(wrong.consume("$url/other").isEmpty())
        assertTrue(wrong.consume(url).isEmpty())
        assertEquals(0, calls)
    }

    @Test fun noRaceOrLateDeliveryAfterAccountSwitch() = runTest {
        var active = true
        val started = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val handoff = BrowserSessionHandoff(url, { active }) {
            started.complete(Unit)
            resume.await()
            listOf(fixture)
        }
        val first = async { handoff.consume(url) }
        started.await()
        assertTrue(handoff.consume(url).isEmpty())
        active = false
        resume.complete(Unit)
        assertTrue(first.await().isEmpty())
        assertFalse(handoff.validFor(url))
    }

    @Test fun failuresFallBackButCancellationPropagates() = runTest {
        val failed = BrowserSessionHandoff(url, { true }) { error("unavailable") }
        assertTrue(failed.consume(url).isEmpty())
        val cancelled = BrowserSessionHandoff(url, { true }) { throw CancellationException() }
        assertFailsWith<CancellationException> { cancelled.consume(url) }
    }
}
