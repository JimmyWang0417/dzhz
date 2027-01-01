package com.xjtu.toolbox.plugin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PluginInstallConsentTest {
    private val manifest = PluginManifest(
        id = "test.consent",
        name = "Test",
        versionCode = 1,
        requiredCapabilities = listOf("cap.back_handler", "cap.storage", "cap.http", "cap.reminder"),
        optionalCapabilities = listOf("cap.user_profile"),
    )

    @Test
    fun bothSensitiveAndExplicitConsentCapabilitiesMustBeGranted() {
        assertEquals(listOf("cap.http", "cap.reminder"), manifest.missingRequiredConsent(emptySet(), emptySet()))
        assertEquals(listOf("cap.reminder"), manifest.missingRequiredConsent(setOf("cap.http"), emptySet()))
        val granted = setOf("cap.http", "cap.reminder")
        assertTrue(manifest.missingRequiredConsent(granted, setOf("cap.user_profile")).isEmpty())
        assertEquals(listOf("cap.http"), manifest.missingRequiredConsent(granted, setOf("cap.http")))
    }

    @Test
    fun explicitDenialsAreComparedUsingCanonicalNames() {
        val denied = listOf("core.ui", "cap.storage")
        val all = manifest.requiredCapabilities
        assertEquals(denied, manifest.missingRequiredConsent(all, denied))
        assertEquals(denied, manifest.missingRequiredConsent(all, listOf("cap.back_handler", "cap.storage")))
    }
}
