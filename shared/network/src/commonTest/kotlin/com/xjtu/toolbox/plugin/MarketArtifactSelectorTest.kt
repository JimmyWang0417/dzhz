package com.xjtu.toolbox.plugin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MarketArtifactSelectorTest {
    private val shaDex = "1111111111111111111111111111111111111111111111111111111111111111"
    private val shaJs = "2222222222222222222222222222222222222222222222222222222222222222"

    private fun multiArtifactEntry(
        dexMinHost: Int = 100,
        jsMinHost: Int = 100,
        jsReqCaps: List<String> = emptyList(),
        jsOptCaps: List<String> = listOf("timer.bg", "haptics"),
        jsSha: String = shaJs,
    ) = MarketEntry(
        id = "top.dzhz.plugin.demo",
        name = "Demo",
        summary = "Multi-platform demo",
        isWeb = false,
        version = "1.0.0",
        author = "Tester",
        versionCode = 100,
        rawType = "dex",
        artifacts = listOf(
            MarketArtifact(
                platform = "android",
                runtime = "dex",
                minHostVersionCode = dexMinHost,
                download = "https://example.com/demo-dex.zip",
                sha256 = shaDex,
            ),
            MarketArtifact(
                platform = "all",
                runtime = "js-v1",
                minHostVersionCode = jsMinHost,
                requiredCapabilities = jsReqCaps,
                optionalCapabilities = jsOptCaps,
                download = "https://example.com/demo-js.zip",
                sha256 = jsSha,
            ),
        ),
    )

    @Test
    fun runtimeScopedCapabilitiesDoNotLeakToFallbackArtifacts() {
        val env = PluginHostEnvironment(
            platform = "android",
            supportedRuntimes = setOf("dex", "js-v1"),
            hostVersionCode = 120,
            supportedCapabilities = setOf("core.ui", "core.pkg_file"),
            capabilityRuntimes = setOf("dex"),
        )
        val base = multiArtifactEntry()
        val dex = base.artifacts.first().copy(requiredCapabilities = listOf("cap.agent_handoff"))
        val js = base.artifacts.last().copy(requiredCapabilities = listOf("core.ui"))
        val entry = base.copy(artifacts = listOf(dex, js))
        val rejection = assertIs<ArtifactSelectionResult.Incompatible>(MarketArtifactSelector.select(entry, env))
        assertEquals("missing_capability", rejection.reasonCode)
        val fallback = js.copy(requiredCapabilities = emptyList(), optionalCapabilities = listOf("cap.back_handler"))
        val chosen = assertIs<ArtifactSelectionResult.Selected>(
            MarketArtifactSelector.select(entry.copy(artifacts = listOf(dex, fallback)), env),
        )
        assertEquals("js-v1", chosen.artifact.runtime)
        assertEquals(listOf("cap.back_handler"), chosen.degradedOptionalCapabilities)
        val supported = dex.copy(
            requiredCapabilities = listOf("cap.back_handler"),
            optionalCapabilities = listOf("core.pkg_file", "cap.custom_schedule_draft"),
        )
        val selected = assertIs<ArtifactSelectionResult.Selected>(
            MarketArtifactSelector.select(entry.copy(artifacts = listOf(supported, fallback)), env),
        )
        assertEquals("dex", selected.artifact.runtime)
        assertEquals(listOf("cap.custom_schedule_draft"), selected.degradedOptionalCapabilities)
        val jsHost = env.copy(capabilityRuntimes = setOf("js-v1"))
        assertEquals(emptyList(), jsHost.missingCapabilities("js", listOf("core.ui")))
        assertEquals(emptySet(), jsHost.copy(jsEnabledByChannel = false).supportedCapabilitiesFor("js"))
        assertEquals(emptySet(), jsHost.supportedCapabilitiesFor("web"))
    }

    @Test
    fun androidPrefersDexOverJsWhenBothCompatible() {
        val env = PluginHostEnvironment(
            platform = "android",
            supportedRuntimes = setOf("dex", "js-v1"),
            hostVersionCode = 120,
            supportedCapabilities = setOf("ui.render"),
        )
        val result = MarketArtifactSelector.select(multiArtifactEntry(), env)
        val selected = assertIs<ArtifactSelectionResult.Selected>(result)
        assertEquals("dex", selected.artifact.runtime)
        assertEquals("https://example.com/demo-dex.zip", selected.artifact.download)
    }

    @Test
    fun harmonyOsAndIosSelectJsAndReportDegradedOptionalCapabilities() {
        val entry = multiArtifactEntry(jsOptCaps = listOf("timer.bg", "haptics"))
        for (platform in listOf("harmonyos", "ohos", "ios")) {
            val env = PluginHostEnvironment(
                platform = platform,
                supportedRuntimes = setOf("js-v1", "web"),
                hostVersionCode = 120,
                supportedCapabilities = setOf("haptics"),
            )
            val result = MarketArtifactSelector.select(entry, env)
            val selected = assertIs<ArtifactSelectionResult.Selected>(result)
            assertEquals("js-v1", selected.artifact.runtime)
            assertEquals(listOf("timer.bg"), selected.degradedOptionalCapabilities)
        }
    }

    @Test
    fun neverFallsBackToDexWhenDexRuntimeNotSupported() {
        val dexOnly = MarketEntry(
            id = "top.dzhz.plugin.dexonly",
            name = "DexOnly",
            summary = "s",
            isWeb = false,
            version = "1.0.0",
            author = "Tester",
            versionCode = 10,
            download = "https://example.com/only-dex.zip",
            sha256 = shaDex,
        )
        val harmonyEnv = PluginHostEnvironment(
            platform = "harmonyos",
            supportedRuntimes = setOf("js-v1", "web"),
            hostVersionCode = 999,
            supportedCapabilities = setOf("ui.render"),
        )
        val result = MarketArtifactSelector.select(dexOnly, harmonyEnv)
        val incompatible = assertIs<ArtifactSelectionResult.Incompatible>(result)
        assertEquals("no_compatible_artifact", incompatible.reasonCode)
    }

    @Test
    fun jsDisabledByChannelBlocksJsOnlyButAllowsDexOnAndroid() {
        val jsOnly = MarketEntry(
            id = "top.dzhz.plugin.jsonly",
            name = "JsOnly",
            summary = "s",
            isWeb = false,
            version = "1.0.0",
            author = "Tester",
            versionCode = 10,
            rawType = "js-v1",
            artifacts = listOf(
                MarketArtifact(
                    platform = "all",
                    runtime = "js-v1",
                    download = "https://example.com/js.zip",
                    sha256 = shaJs,
                ),
            ),
        )
        val androidNoJs = PluginHostEnvironment(
            platform = "android",
            supportedRuntimes = setOf("dex", "js-v1"),
            hostVersionCode = 200,
            supportedCapabilities = emptySet(),
            jsEnabledByChannel = false,
        )
        val blocked = assertIs<ArtifactSelectionResult.Incompatible>(MarketArtifactSelector.select(jsOnly, androidNoJs))
        assertEquals("js_disabled_by_channel", blocked.reasonCode)

        val fallbackDex = assertIs<ArtifactSelectionResult.Selected>(
            MarketArtifactSelector.select(multiArtifactEntry(), androidNoJs),
        )
        assertEquals("dex", fallbackDex.artifact.runtime)
    }

    @Test
    fun reportsHostTooOldMissingCapabilityAndInvalidSha256() {
        val iosEnv = PluginHostEnvironment(
            platform = "ios",
            supportedRuntimes = setOf("js-v1"),
            hostVersionCode = 100,
            supportedCapabilities = setOf("ui.render"),
        )

        val tooOld = assertIs<ArtifactSelectionResult.Incompatible>(
            MarketArtifactSelector.select(multiArtifactEntry(jsMinHost = 150), iosEnv),
        )
        assertEquals("host_too_old", tooOld.reasonCode)

        val missingCap = assertIs<ArtifactSelectionResult.Incompatible>(
            MarketArtifactSelector.select(multiArtifactEntry(jsReqCaps = listOf("ble.gatt")), iosEnv),
        )
        assertEquals("missing_capability", missingCap.reasonCode)

        val missingSha = assertIs<ArtifactSelectionResult.Incompatible>(
            MarketArtifactSelector.select(multiArtifactEntry(jsSha = "invalid"), iosEnv),
        )
        assertEquals("missing_sha256", missingSha.reasonCode)
    }

    @Test
    fun prefersExactPlatformMatchOverAll() {
        val entry = MarketEntry(
            id = "top.dzhz.plugin.exact",
            name = "Exact",
            summary = "s",
            isWeb = false,
            version = "1.0.0",
            author = "Tester",
            versionCode = 10,
            rawType = "js-v1",
            artifacts = listOf(
                MarketArtifact(
                    platform = "all",
                    runtime = "js-v1",
                    download = "https://example.com/all.zip",
                    sha256 = shaJs,
                ),
                MarketArtifact(
                    platform = "harmonyos",
                    runtime = "js-v1",
                    download = "https://example.com/harmonyos.zip",
                    sha256 = shaDex,
                ),
            ),
        )
        val env = PluginHostEnvironment(
            platform = "ohos",
            supportedRuntimes = setOf("js"),
            hostVersionCode = 100,
            supportedCapabilities = emptySet(),
        )
        val selected = assertIs<ArtifactSelectionResult.Selected>(MarketArtifactSelector.select(entry, env))
        assertEquals("https://example.com/harmonyos.zip", selected.artifact.download)
        assertEquals(shaDex, selected.artifact.sha256)
    }

    @Test
    fun selectsArtifactOnlyEntryAndIgnoresUnsafeArtifactUrl() {
        val entry = MarketEntry(
            id = "top.dzhz.plugin.artifactonly",
            name = "ArtifactOnly",
            summary = "s",
            isWeb = false,
            version = "1.0.0",
            author = "Tester",
            versionCode = 20,
            download = "",
            sha256 = "",
            rawType = "dex",
            artifacts = listOf(
                MarketArtifact(
                    platform = "android",
                    runtime = "dex",
                    download = "https://127.0.0.1/evil.zip",
                    sha256 = shaDex,
                ),
                MarketArtifact(
                    platform = "android",
                    runtime = "dex",
                    minHostVersionCode = 10,
                    download = "https://cdn.example.com/good-dex.zip",
                    mirrors = listOf("https://mirror.example.com/good-dex.zip"),
                    sha256 = shaDex,
                ),
                MarketArtifact(
                    platform = "all",
                    runtime = "js-v1",
                    download = "https://cdn.example.com/good-js.zip",
                    sha256 = shaJs,
                ),
            ),
        )
        val androidEnv = PluginHostEnvironment(
            platform = "android",
            supportedRuntimes = setOf("dex", "web", "web-ui"),
            hostVersionCode = 120,
            supportedCapabilities = emptySet(),
        )
        val selected = assertIs<ArtifactSelectionResult.Selected>(MarketArtifactSelector.select(entry, androidEnv))
        assertEquals("https://cdn.example.com/good-dex.zip", selected.artifact.download)
        assertEquals(listOf("https://mirror.example.com/good-dex.zip"), selected.artifact.mirrors)
        assertEquals(shaDex, selected.artifact.sha256)
    }
}
