package com.xjtu.toolbox.settings

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SeamlessPreferenceTest {
    @Test fun unavailableProtocolNeverDisplaysAnEnabledRestoredChoice() {
        for (protocol in listOf(-1, 0)) {
            val state = SeamlessPreferenceState(protocol, selected = true)
            assertFalse(state.supported)
            assertFalse(state.checked)
        }
    }

    @Test fun supportedProtocolRespectsTheStoredChoice() {
        assertTrue(SeamlessPreferenceState(2, false).supported)
        assertFalse(SeamlessPreferenceState(2, false).checked)
        assertTrue(SeamlessPreferenceState(2, true).checked)
    }
}
