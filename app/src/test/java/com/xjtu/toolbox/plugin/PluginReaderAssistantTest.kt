package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.plugin.api.PluginApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PluginReaderAssistantTest {
    @Test
    fun declaredReaderAssistantSurvivesValidationAndInstallationMapping() {
        val manifest = parse(
            ""","readerAssistant":{"actionLabel":"讲解本页","presentation":"agent_panel","prompt":"解释{page}"}""",
        )
        validatePackageManifest(manifest)

        assertEquals(
            PluginReaderAssistant("讲解本页", PluginReaderPresentation.AgentPanel, "解释{page}"),
            manifest.toRuntimeManifest().readerAssistant,
        )
    }

    @Test
    fun olderManifestsStillParseAndInvalidDeclarationsAreRejected() {
        val existing = parse("")
        validatePackageManifest(existing)
        assertNull(existing.toRuntimeManifest().readerAssistant)
        assertThrows(IllegalArgumentException::class.java) {
            validatePackageManifest(parse(""","readerAssistant":{"actionLabel":" ","prompt":"解释这一页"}"""))
        }
    }

    @Test
    fun annotationPalettesAreOptInAndValidateTheirColors() {
        val extension = ""","readerAnnotations":{
            "ink":[{"label":"蓝色","rgb":"#1943B5"}],
            "highlighter":[{"label":"黄色","rgb":"#FFC107"}]
        }"""
        val current = parse(extension)
        validatePackageManifest(current)
        assertEquals(
            PluginReaderAnnotations(
                listOf(PluginReaderColor("蓝色", "#1943B5")),
                listOf(PluginReaderColor("黄色", "#FFC107")),
            ),
            current.toRuntimeManifest().readerAnnotations,
        )
        assertNull(parse("").toRuntimeManifest().readerAnnotations)
        assertThrows(IllegalArgumentException::class.java) {
            validatePackageManifest(parse(extension.replace("#FFC107", "yellow")))
        }
    }

    @Test
    fun brushWidthsComeFromTheSignedProfileAndRequireCompatibleHost() {
        val profile = ""","readerAnnotations":{
            "ink":[{"label":"蓝色","rgb":"#1943B5"}],
            "highlighter":[{"label":"黄色","rgb":"#FFC107"}],
            "inkWidths":{"minPercent":30,"maxPercent":230,"defaultPercent":68}
        }"""
        val valid = parse(profile, minHost = 107)
        validatePackageManifest(valid)
        assertEquals(
            PluginReaderWidths(30, 230, 68),
            valid.toRuntimeManifest().readerAnnotations?.inkWidths,
        )
        assertNull(valid.toRuntimeManifest().readerAnnotations?.highlighterWidths)
        for (invalid in listOf(
            parse(profile, minHost = 106),
            parse(profile.replace("\"defaultPercent\":68", "\"defaultPercent\":231"), minHost = 107),
            parse(profile.replace("\"maxPercent\":230", "\"maxPercent\":30"), minHost = 107),
            parse(profile.replace("\"maxPercent\":230", "\"maxPercent\":301"), minHost = 107),
        )) {
            assertThrows(IllegalArgumentException::class.java) { validatePackageManifest(invalid) }
        }
    }

    @Test
    fun expandedPalettesRequireHost107EvenWithoutBrushWidths() {
        fun colors(count: Int) = (1..count).joinToString(",") {
            """{"label":"Color $it","rgb":"#${it.toString(16).padStart(6, '0')}"}"""
        }
        fun profile(ink: Int, highlighter: Int) = ""","readerAnnotations":{
            "ink":[${colors(ink)}],"highlighter":[${colors(highlighter)}]
        }"""
        validatePackageManifest(parse(profile(6, 6), minHost = 106))
        validatePackageManifest(parse(profile(16, 16), minHost = 107))
        assertThrows(IllegalArgumentException::class.java) {
            validatePackageManifest(parse(profile(7, 6), minHost = 106))
        }
        assertThrows(IllegalArgumentException::class.java) {
            validatePackageManifest(parse(profile(6, 7), minHost = 106))
        }
    }

    private fun parse(extension: String, minHost: Int = 0): PluginPackageManifest = parsePackageManifest(
        """
        {
          "id":"top.dzhz.plugin.sample",
          "name":"测试插件",
          "versionCode":1,
          "minAppVersionCode":$minHost,
          "apiVersion":${PluginApi.VERSION},
          "pubkey":"placeholder",
          "files":[{"path":"plugin.apk","sha256":"${"0".repeat(64)}","size":1}],
          "dex":{"apk":"plugin.apk","entryClass":"Sample",
                 "pages":[{"id":"index","title":"测试"}]$extension}
        }
        """.trimIndent().encodeToByteArray(),
    )
}
