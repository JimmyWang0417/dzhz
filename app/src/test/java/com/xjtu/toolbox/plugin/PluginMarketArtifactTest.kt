package com.xjtu.toolbox.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PluginMarketArtifactTest {
    private val shaDex = "1111111111111111111111111111111111111111111111111111111111111111"
    private val shaJs = "2222222222222222222222222222222222222222222222222222222222222222"

    private val env = PluginMarket.androidHostEnvironment(hostVersionCode = 120)

    @Test
    fun resolvesArtifactOnlyEntryPreferringDexOverJs() {
        val entry = MarketEntry(
            id = "top.dzhz.plugin.multi",
            name = "Multi",
            summary = "",
            isWeb = false,
            version = "1.0.0",
            author = "Tester",
            versionCode = 10,
            rawType = "dex",
            artifacts = listOf(
                MarketArtifact(
                    platform = "all",
                    runtime = "js-v1",
                    download = "https://cdn.example.com/multi-js.zip",
                    sha256 = shaJs,
                ),
                MarketArtifact(
                    platform = "android",
                    runtime = "dex",
                    minHostVersionCode = 100,
                    download = "https://cdn.example.com/multi-dex.zip",
                    mirrors = listOf("https://mirror.example.com/multi-dex.zip"),
                    sha256 = shaDex,
                ),
            ),
        )
        val resolved = PluginMarket.resolveDownloadArtifact(entry, env)
        assertEquals("dex", resolved.runtime)
        assertEquals("https://cdn.example.com/multi-dex.zip", resolved.download)
        assertEquals(listOf("https://mirror.example.com/multi-dex.zip"), resolved.mirrors)
        assertEquals(shaDex, resolved.sha256)
    }

    @Test
    fun resolvesLegacyEntryWithoutArtifacts() {
        val entry = MarketEntry(
            id = "top.dzhz.plugin.legacy",
            name = "Legacy",
            summary = "",
            isWeb = false,
            version = "1.0.0",
            author = "Tester",
            versionCode = 5,
            download = "https://cdn.example.com/legacy.zip",
            mirrors = listOf("https://mirror.example.com/legacy.zip"),
            sha256 = shaDex,
        )
        val resolved = PluginMarket.resolveDownloadArtifact(entry, env)
        assertEquals("https://cdn.example.com/legacy.zip", resolved.download)
        assertEquals(shaDex, resolved.sha256)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsLegacyEntryMissingSha256() {
        val entry = MarketEntry(
            id = "top.dzhz.plugin.nosha",
            name = "NoSha",
            summary = "",
            isWeb = false,
            version = "1.0.0",
            author = "Tester",
            download = "https://cdn.example.com/nosha.zip",
            sha256 = "",
        )
        PluginMarket.resolveDownloadArtifact(entry, env)
    }

    @Test
    fun rejectsEntryWithOnlyUnsupportedRuntimeArtifact() {
        val entry = MarketEntry(
            id = "top.dzhz.plugin.harmonyonly",
            name = "HarmonyOnly",
            summary = "",
            isWeb = false,
            version = "1.0.0",
            author = "Tester",
            rawType = "js-v1",
            artifacts = listOf(
                MarketArtifact(
                    platform = "harmonyos",
                    runtime = "js-v1",
                    download = "https://cdn.example.com/h.zip",
                    sha256 = shaJs,
                ),
            ),
        )
        val failed = runCatching { PluginMarket.resolveDownloadArtifact(entry, env) }.exceptionOrNull()
        assertTrue("Expected IOException, got $failed", failed is IOException)
    }
}
