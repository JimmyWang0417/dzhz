package com.xjtu.toolbox.ios

import com.xjtu.toolbox.agent.AgentPendingPrompt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class IosPluginTransfersTest {
    @Test
    fun scheduleDraftCannotCrossAccountsOrBeRevivedBySwitchingBack() {
        var account: String? = "a"
        val host = IosPluginScheduleDrafts("a", IosPluginLifecycle()) { account }
        val other = IosPluginScheduleDrafts("b", IosPluginLifecycle()) { account }
        val draft = buildJsonObject { put("title", "private") }
        assertTrue(host.offer("plugin", 0, draft))
        account = "b"
        assertNull(other.consume())
        assertNull(host.read("plugin"))
        assertFalse(host.offer("plugin", 0, draft))
        assertNull(host.consume())
        account = "a"
        assertNull(host.consume())
        account = null
        assertFalse(host.offer("plugin", 0, draft))
    }

    @Test
    fun scheduleEditorOnlyReceivesTheNewestProposalOnce() {
        val host = IosPluginScheduleDrafts("a", IosPluginLifecycle()) { "a" }
        val first = buildJsonObject { put("title", "first") }
        val latest = buildJsonObject { put("title", "latest") }
        assertTrue(host.offer("first", 0, first))
        assertNull(host.read("other"))
        assertTrue(host.offer("other", 0, latest))
        host.clear("first")
        assertNull(host.read("first"))
        assertEquals(latest, host.read("other"))
        assertEquals(latest, host.consume())
        assertNull(host.consume())
        assertTrue(host.offer("other", 0, first))
        host.clear("other")
        assertNull(host.consume())
    }

    @Test
    fun scheduleDraftExpiresWithTheInstallationAndWorkspace() {
        val lifecycle = IosPluginLifecycle()
        val host = IosPluginScheduleDrafts("a", lifecycle) { "a" }
        val draft = buildJsonObject { put("title", "private") }
        assertTrue(host.offer("plugin", 0, draft))
        lifecycle.invalidate("plugin")
        lifecycle.enable("plugin")
        assertNull(host.read("plugin"))
        assertNull(host.consume())
        assertFalse(host.offer("plugin", 0, draft))
        assertTrue(host.offer("plugin", 1, draft))
        lifecycle.dispose()
        host.clear()
        assertNull(host.consume())
        assertFalse(host.offer("plugin", 1, draft))
    }

    @Test
    fun onlyTheOwningAccountCanReceiveAndUseADraft() = runTest {
        var account = "a"
        val host = IosPluginAgentHandoffs("a", IosPluginLifecycle()) { account }
        val other = IosPluginAgentHandoffs("b", IosPluginLifecycle()) { account }
        val pending = async(start = CoroutineStart.UNDISPATCHED) { host.request("plugin", "a", "context") {} }
        account = "b"
        assertFalse(other.consume { error("Other host must not receive a draft") })
        assertFalse(host.consume { error("Account switched before delivery") })
        assertFalse(pending.await())
        assertFalse(host.request("plugin", "a", null) { error("Old host must not navigate") })

        account = "a"
        val next = async(start = CoroutineStart.UNDISPATCHED) { host.request("plugin", "draft", "context") {} }
        var received: AgentPendingPrompt.Pending? = null
        assertTrue(host.consume { received = it })
        assertTrue(next.await())
        val draft = assertNotNull(received)
        assertEquals("draft", draft.text)
        assertEquals("plugin", draft.label)
        assertEquals("context", draft.snapshot)
        assertTrue(draft.draftOnly)
        assertTrue(draft.isCurrent())
        account = "b"
        assertFalse(draft.isCurrent())
        assertFalse(host.consume { error("Draft must not be consumed twice") })
    }

    @Test
    fun cancelledExpiredAndRetiredDraftsCannotBeReplayed() = runTest {
        val lifecycle = IosPluginLifecycle()
        val host = IosPluginAgentHandoffs("a", lifecycle) { "a" }
        val cancelled = async(start = CoroutineStart.UNDISPATCHED) { host.request("plugin", "cancel", null) {} }
        cancelled.cancelAndJoin()
        assertFalse(host.consume { error("Cancelled draft") })
        assertFalse(host.request("plugin", "expired", null) {})
        assertFalse(host.consume { error("Expired draft") })
        val retired = async(start = CoroutineStart.UNDISPATCHED) { host.request("plugin", "old", null) {} }
        lifecycle.invalidate("plugin")
        lifecycle.enable("plugin")
        assertFalse(host.consume { error("Reinstalled plugin") })
        assertFalse(retired.await())
        val closed = async(start = CoroutineStart.UNDISPATCHED) { host.request("plugin", "closed", null) {} }
        lifecycle.dispose()
        host.clear()
        assertFalse(closed.await())
        assertFalse(host.consume { error("Disposed host") })
        assertFalse(host.request("plugin", "late", null) { error("Disposed host must not navigate") })
    }

    @Test
    fun replacingADraftCannotClearTheNewRequest() = runTest {
        val host = IosPluginAgentHandoffs("a", IosPluginLifecycle()) { "a" }
        val first = async(start = CoroutineStart.UNDISPATCHED) { host.request("plugin", "old", null) {} }
        val second = async(start = CoroutineStart.UNDISPATCHED) { host.request("plugin", "new", null) {} }
        assertFalse(first.await())
        host.clear("other")
        assertTrue(host.consume { assertEquals("new", it.text) })
        assertTrue(second.await())
    }

    @Test
    fun failedWritesAndPresentationErrorsReleaseShareFiles() = runTest {
        val main = StandardTestDispatcher(testScheduler)
        var removals = 0
        val remove: () -> Unit = { removals++ }
        assertFalse(presentIosPluginShare({ false }, remove, main) { error("No file") })
        assertEquals(1, removals)
        assertFalse(presentIosPluginShare({ true }, remove, main) { false })
        assertEquals(2, removals)
        assertFailsWith<IllegalStateException> {
            presentIosPluginShare({ true }, remove, main) { error("Presentation failed") }
        }
        assertEquals(3, removals)
    }

    @Test
    fun cancellationDuringOrJustAfterWritingReleasesShareFiles() = runTest {
        val main = StandardTestDispatcher(testScheduler)
        var removals = 0
        val during = async(start = CoroutineStart.UNDISPATCHED) {
            presentIosPluginShare({ awaitCancellation() }, { removals++ }, main) { error("No file") }
        }
        during.cancelAndJoin()
        assertEquals(1, removals)
        val beforePresentation = async(start = CoroutineStart.UNDISPATCHED) {
            presentIosPluginShare({ true }, { removals++ }, main) { error("Must not present") }
        }
        beforePresentation.cancelAndJoin()
        assertEquals(2, removals)
    }

    @Test
    fun onlyDismissalCleansUpAfterPresentationEvenIfCallerCancels() = runTest {
        val main = StandardTestDispatcher(testScheduler)
        val dismiss = CompletableDeferred<() -> Unit>()
        var removals = 0
        val request = async {
            val caller = coroutineContext.job
            presentIosPluginShare({ true }, { removals++ }, main) {
                dismiss.complete(it)
                caller.cancel()
                true
            }
        }
        request.join()
        assertTrue(request.isCancelled)
        assertEquals(0, removals)
        dismiss.await().invoke()
        assertEquals(1, removals)
    }
}
