package com.xjtu.toolbox.tips

import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TipsAvailabilityTest {
    @Test
    fun disablingAgentPreservesOtherAndroidTips() {
        val widgets = Tip("widgets", TipKind.FEATURE, "Widgets", "", androidOnly = true)
        val assistant = Tip("agent", TipKind.FEATURE, "Agent", "", AppRoute.Agent, androidOnly = true)

        assertTrue(widgets.shownOn(null, agentEnabled = false))
        assertFalse(assistant.shownOn(null, agentEnabled = false))
        assertTrue(assistant.shownOn(null))
    }
}
