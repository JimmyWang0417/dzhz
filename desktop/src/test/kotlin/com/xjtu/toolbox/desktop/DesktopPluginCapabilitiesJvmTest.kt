package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.plugin.ArtifactSelectionResult
import com.xjtu.toolbox.plugin.MarketArtifact
import com.xjtu.toolbox.plugin.MarketArtifactSelector
import com.xjtu.toolbox.plugin.MarketEntry
import com.xjtu.toolbox.plugin.PluginManifest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DesktopPluginCapabilitiesJvmTest {
    private val host = DesktopPluginHost(onNavigate = {}, onOpenUrl = {})
    private val runtimes = setOf("web", "web-ui", "declarative")
    private val capabilities = listOf("cap.custom_schedule_draft", "cap.agent_handoff")

    private fun legacy(runtime: String) = MarketEntry(
        id = "sample",
        name = "Sample",
        summary = "",
        isWeb = runtime == "web",
        isWebUi = runtime == "web-ui",
        rawType = runtime,
        version = "1.0",
        author = "example",
        download = "https://example.org/sample.zip",
        sha256 = "a".repeat(64),
    )

    @Test
    fun desktopKeepsLegacyPackagesAndDegradesOptionalCapabilities() = runTest {
        val env = host.hostEnvironment
        assertEquals(runtimes, env.supportedRuntimes)
        assertTrue(host.supportedCapabilityIds().isEmpty())
        for (runtime in runtimes) {
            val entry = legacy(runtime)
            assertNull(host.unsupportedReason(entry))
            val optional = entry.copy(optionalCapabilities = capabilities)
            val selected = assertIs<ArtifactSelectionResult.Selected>(MarketArtifactSelector.select(optional, env))
            assertEquals(capabilities, selected.degradedOptionalCapabilities)
            val required = entry.copy(requiredCapabilities = capabilities)
            val rejected = assertIs<ArtifactSelectionResult.Incompatible>(MarketArtifactSelector.select(required, env))
            assertEquals("missing_capability", rejected.reasonCode)
            assertEquals(rejected.message, host.unsupportedReason(required))
            val failure = assertFailsWith<IllegalArgumentException> { host.inspectMarketForEnv(required) }
            assertEquals(rejected.message, failure.message)
        }
    }

    @Test
    fun desktopUsesCompatibleFallbackWhenThePreferredArtifactRequiresABridge() {
        val legacyDex = legacy("dex")
        val preferred = MarketArtifact(
            platform = "desktop",
            runtime = "web",
            requiredCapabilities = capabilities,
            download = legacyDex.download,
            sha256 = legacyDex.sha256,
        )
        val blocked = legacyDex.copy(artifacts = listOf(preferred))
        assertTrue(assertNotNull(host.unsupportedReason(blocked)).contains(capabilities.first()))
        val fallback = preferred.copy(platform = "all", runtime = "declarative", requiredCapabilities = emptyList())
        val mixed = blocked.copy(artifacts = listOf(preferred, fallback))
        val selected = assertIs<ArtifactSelectionResult.Selected>(MarketArtifactSelector.select(mixed, host.hostEnvironment))
        assertEquals(fallback, selected.artifact)
        assertNull(host.unsupportedReason(mixed))
    }

    @Test
    fun localManifestIsCheckedEvenWhenTheMarketOmitsRequirements() {
        for (runtime in runtimes) {
            val manifest = PluginManifest(id = "sample", name = "Sample", type = runtime, versionCode = 1)
            assertNull(desktopUnsupportedManifestReason(manifest))
            assertNull(desktopUnsupportedManifestReason(manifest.copy(optionalCapabilities = capabilities)))
            val reason = desktopUnsupportedManifestReason(manifest.copy(requiredCapabilities = capabilities))
            assertTrue(assertNotNull(reason).contains(capabilities.first()))
        }
    }
}
