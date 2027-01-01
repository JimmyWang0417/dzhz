package com.xjtu.toolbox.plugin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MobileInstallCapabilityTest {
    private val host = PluginHostEnvironment(
        platform = "ios",
        supportedRuntimes = setOf("js-v1", "web", "declarative"),
        hostVersionCode = 1,
        supportedCapabilities = setOf("core.ui", "cap.http"),
        capabilityRuntimes = setOf("js-v1"),
    )

    private fun review(
        type: String,
        required: List<String> = emptyList(),
        optional: List<String> = emptyList(),
        previous: PluginRecord? = null,
    ) = object : PluginInstallReview {
        override val manifest = PluginManifest(
            id = "example.plugin", name = "Example", versionCode = 2, type = type,
            requiredCapabilities = required, optionalCapabilities = optional,
        )
        override val previousRecord = previous
    }

    @Test
    fun requiredConsentCannotBeSkippedEvenForNonSensitivePermissions() {
        val pending = review("js", required = listOf("cap.reminder"), optional = listOf("cap.storage"))
        val state = computeInstallCapabilityState(pending, setOf("cap.reminder", "cap.storage"))
        assertFalse(state.canInstall(emptyMap()))
        assertFalse(state.canInstall(mapOf("cap.reminder" to false, "cap.storage" to true)))
        val accepted = mapOf("cap.reminder" to true)
        assertTrue(state.canInstall(accepted))
        val (granted, denied) = computeInstallCapabilityDecisions(state, accepted)
        assertEquals(listOf("cap.reminder"), granted)
        assertEquals(listOf("cap.storage"), denied)
    }

    @Test
    fun formerlyDeniedOptionalCapabilityRequiresConsentWhenPromotedToRequired() {
        val old = review("js", optional = listOf("cap.http"))
            .installRecordWithCapabilities("test", 0L, emptyList(), listOf("cap.http"))
        val pending = review("js", required = listOf("cap.http"), previous = old)
        val state = computeInstallCapabilityState(pending, host.supportedCapabilitiesFor("js"))
        assertEquals(listOf("cap.http"), state.consentTargets)
        assertFalse(state.canInstall(emptyMap()))
        val accepted = mapOf("cap.http" to true)
        assertTrue(state.canInstall(accepted))
        assertEquals(listOf("cap.http") to emptyList<String>(), computeInstallCapabilityDecisions(state, accepted))
    }

    @Test
    fun compatibleUpdatesKeepConsentAndAnExplicitRefusalTakesPrecedence() {
        val old = review("js", required = listOf("cap.http"))
            .installRecordWithCapabilities("test", 0L, listOf("cap.http"), emptyList())
        fun state(previous: PluginRecord) = computeInstallCapabilityState(
            review("js", required = listOf("cap.http"), previous = previous),
            host.supportedCapabilitiesFor("js"),
        )
        assertTrue(state(old).canInstall(emptyMap()))
        assertEquals(setOf("cap.http"), state(old).granted)
        val refused = state(old.copy(deniedCapabilities = listOf("cap.http")))
        assertFalse(refused.canInstall(emptyMap()))
        assertTrue(refused.granted.isEmpty())
        assertEquals(listOf("cap.http"), refused.consentTargets)
    }

    @Test
    fun webCannotInheritJsGrantsOrRequestConsentForUnavailableCapabilities() {
        val previous = review("js", optional = listOf("core.ui", "cap.http"))
            .installRecordWithCapabilities("test", 0L, listOf("core.ui", "cap.http"), emptyList())
        val pending = review("web", listOf("cap.back_handler"), listOf("cap.http"), previous)
        val state = computeInstallCapabilityState(pending, host.supportedCapabilitiesFor("web"))
        assertEquals(listOf("core.ui"), state.missingRequired)
        assertFalse(state.canInstall(mapOf("core.ui" to true)))
        assertEquals(listOf("cap.http"), state.degradedOptional)
        assertTrue(state.consentTargets.isEmpty())
        val grants = computeInstallCapabilityDecisions(state, mapOf("cap.http" to true)).first
        assertTrue(grants.isEmpty())
    }

    @Test
    fun emptyDesktopSetAllowsAnOptionalOnlyPackageWithoutGrantingAnything() {
        val pending = review("declarative", optional = listOf("core.ui", "cap.http"))
        val state = computeInstallCapabilityState(pending, emptySet())
        assertTrue(state.missingRequired.isEmpty())
        assertEquals(listOf("core.ui", "cap.http"), state.degradedOptional)
        assertTrue(state.consentTargets.isEmpty())
        assertTrue(computeInstallCapabilityDecisions(state, emptyMap()).first.isEmpty())
    }

    @Test
    fun jsSupportsAliasesAndOnlyOffersConsentForAvailableSensitiveCapabilities() {
        val pending = review("js", listOf("cap.back_handler"), listOf("cap.http", "cap.secure_storage"))
        val state = computeInstallCapabilityState(pending, host.supportedCapabilitiesFor("js"))
        assertTrue(state.missingRequired.isEmpty())
        assertEquals(listOf("cap.secure_storage"), state.degradedOptional)
        assertEquals(listOf("cap.http"), state.consentTargets)
        val (granted, denied) = computeInstallCapabilityDecisions(state, emptyMap())
        assertEquals(listOf("core.ui"), granted)
        assertEquals(listOf("cap.http"), denied)
        val consent = mapOf("cap.http" to true, "cap.secure_storage" to true)
        assertEquals(listOf("core.ui", "cap.http"), computeInstallCapabilityDecisions(state, consent).first)
    }
}
