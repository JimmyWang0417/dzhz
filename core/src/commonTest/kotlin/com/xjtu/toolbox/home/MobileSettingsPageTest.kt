package com.xjtu.toolbox.home

import com.xjtu.toolbox.demo.usesGuestSettings
import kotlin.test.*

class MobileSettingsPageTest {
    @Test fun logoutRestoresGuestAndDemoKeepsItsOwnCapabilities() {
        assertTrue(usesGuestSettings(hasCredentials = false, demo = false))
        assertFalse(usesGuestSettings(hasCredentials = true, demo = false))
        assertFalse(usesGuestSettings(hasCredentials = false, demo = true))
        assertFalse(usesGuestSettings(hasCredentials = true, demo = true))
    }
}
