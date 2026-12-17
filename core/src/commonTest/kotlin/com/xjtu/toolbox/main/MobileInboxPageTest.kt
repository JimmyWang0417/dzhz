package com.xjtu.toolbox.main

import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MobileInboxPageTest {
    @AfterTest fun clearPrompt() {
        AgentPendingPrompt.consume()
    }

    @Test fun forwardedPageIsAnEditableDraftBoundToItsOriginalAccount() {
        var active = true
        val routes = mutableListOf<AppRoute>()
        val forward = AgentForward("question", "body", "label")
        sendToPidai(forward, { routes.add(it) }) { active }
        assertEquals(listOf<AppRoute>(AppRoute.Agent), routes)
        val pending = assertNotNull(AgentPendingPrompt.consume())
        assertTrue(pending.draftOnly)
        assertEquals(forward.snapshot, pending.snapshot)
        assertEquals(forward.label, pending.label)
        assertEquals(forward.text, pending.text)
        assertTrue(pending.isCurrent())
        active = false
        assertFalse(pending.isCurrent())
    }

    @Test fun stalePageCannotReplaceAnotherDraftOrNavigate() {
        AgentPendingPrompt.set("draft", draftOnly = true)
        sendToPidai(AgentForward("stale", "body"), { error("navigation from old account") }) { false }
        assertEquals("draft", AgentPendingPrompt.consume()?.text)
    }
}
