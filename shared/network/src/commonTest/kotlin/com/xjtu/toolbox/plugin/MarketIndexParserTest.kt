package com.xjtu.toolbox.plugin

import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarketIndexParserTest {

    private val sample = """
        {
          "schema": 1,
          "updatedAt": "2026-11-26T21:00:00+08:00",
          "tags": ["示例"],
          "plugins": [
            {
              "id": "top.dzhz.plugin.template", "name": "插件模板", "summary": "s", "type": "dex",
              "version": "1.0.1", "versionCode": 13, "minAppVersionCode": 101, "author": "Hz6826",
              "download": "https://example.com/a.zip", "mirrors": ["http://insecure.example.com/a.zip", "https://127.0.0.1/a.zip", "https://m.example.com/a.zip"],
              "sha256": "sha256:EF9513F9906C539486C55C4DDEC069B33ED0EC3070E9D6EEED2D0BC7C1664311",
              "size": 792344, "featured": true, "tags": ["示例"], "extra": {"ignored": true}
            },
            { "id": "bad.type", "name": "x", "type": "apk", "download": "https://e.example.com/x.zip" },
            { "id": "no.https", "name": "x", "type": "web", "download": "http://e.example.com/x.zip" },
            { "id": "ssrf.hex", "name": "x", "type": "web", "download": "https://127.0.0.0x1/x.zip" },
            { "id": "ssrf.octal", "name": "x", "type": "web", "download": "https://0177.0.0.1/x.zip" },
            { "id": "ssrf.v6", "name": "x", "type": "web", "download": "https://[::ffff:127.0.0.1]/x.zip" },
            { "id": "top.dzhz.plugin.template", "name": "重复", "type": "web", "download": "https://e.example.com/y.zip" }
          ]
        }
    """.trimIndent()

    @Test
    fun parsesValidEntriesAndSkipsBadOnes() {
        val index = MarketIndexParser.parse(sample)
        assertEquals(1, index.schema)
        assertEquals(listOf("示例"), index.tags)
        val entry = index.entries.single()
        assertEquals("插件模板", entry.name)
        assertFalse(entry.isWeb)
        assertEquals(13, entry.versionCode)
        assertEquals(792344L, entry.size)
        assertTrue(entry.featured)
        assertEquals("ef9513f9906c539486c55c4ddec069b33ed0ec3070e9d6eeed2d0bc7c1664311", entry.sha256)
        assertEquals(listOf("https://m.example.com/a.zip"), entry.mirrors)
    }

    @Test
    fun htmlFallbackIsRejected() {
        // dzhz.top 是单页应用，文件没部署时会回 index.html
        assertFailsWith<IOException> { MarketIndexParser.parse("<!doctype html><html></html>") }
    }

    @Test
    fun newerSchemaIsRejected() {
        assertFailsWith<IOException> { MarketIndexParser.parse("""{"schema": 99, "plugins": []}""") }
    }

    @Test
    fun tagsFallBackToEntryTags() {
        val index = MarketIndexParser.parse(
            """{"schema":1,"plugins":[{"id":"a.b","name":"n","type":"web","download":"https://e.example.com/a.zip","tags":["生活","工具"]}]}""",
        )
        assertEquals(listOf("生活", "工具"), index.tags)
    }

    @Test
    fun downloadCountAcceptsZeroAndLeavesInvalidOrMissingValuesUnknown() {
        fun parse(fields: String) = MarketIndexParser.parse(
            """{"schema":1,"plugins":[{"id":"a.b","name":"n","type":"web","download":"https://e.example.com/a.zip"$fields}]}""",
        ).entries.single()

        val entry = parse(""","downloadCount":9876543210,"downloadCountUpdatedAt":"2026-12-17T02:00:00Z"""")
        assertEquals(9876543210L, entry.downloadCount)
        assertEquals("2026-12-17T02:00:00Z", entry.downloadCountUpdatedAt)
        assertEquals(0L, parse(""","downloadCount":0""").downloadCount)
        assertNull(parse("").downloadCount)
        for (value in listOf("-1", "null", "1.5", "\"42\"", "true", "{}")) {
            assertNull(parse(""","downloadCount":$value""").downloadCount)
        }
    }

    @Test
    fun parsesMultiArtifactEntryWithoutTopLevelDownload() {
        val shaDex = "1111111111111111111111111111111111111111111111111111111111111111"
        val shaJs = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val json = """
            {
              "schema": 1,
              "plugins": [
                {
                  "id": "top.dzhz.plugin.pomodoro",
                  "name": "Pomodoro",
                  "type": "js-v1",
                  "channel": "beta",
                  "version": "1.2.0-beta.1",
                  "versionCode": 120,
                  "requiredCapabilities": ["ui.render"],
                  "optionalCapabilities": ["timer.bg"],
                  "artifacts": [
                    {
                      "platform": "android",
                      "runtime": "dex",
                      "minHostVersionCode": 108,
                      "download": "https://example.com/pomodoro-dex.zip",
                      "mirrors": ["http://insecure.example.com/m.zip", "https://169.254.169.254/m.zip", "https://mirror.example.com/dex.zip"],
                      "sha256": "SHA256:${shaDex.uppercase()}",
                      "size": 1234
                    },
                    {
                      "platform": "harmonyos",
                      "runtime": "js",
                      "requiredCapabilities": ["ui.render", "js.v1"],
                      "optionalCapabilities": ["notify"],
                      "download": "https://example.com/pomodoro-js.zip",
                      "sha256": "$shaJs",
                      "size": 567
                    },
                    {
                      "platform": "ios",
                      "runtime": "js-v1",
                      "download": "http://insecure.example.com/ios.zip",
                      "sha256": "$shaJs"
                    },
                    {
                      "platform": "ios",
                      "runtime": "js-v1",
                      "download": "https://example.com/bad-sha.zip",
                      "sha256": "not-a-sha256"
                    }
                  ]
                },
                {
                  "id": "top.dzhz.plugin.decl",
                  "name": "Declarative",
                  "type": "declarative",
                  "download": "https://example.com/decl.zip",
                  "sha256": "$shaJs"
                },
                {
                  "id": "top.dzhz.plugin.empty_artifacts",
                  "name": "Empty",
                  "type": "js",
                  "artifacts": [
                    {
                      "platform": "all",
                      "runtime": "js",
                      "download": "http://insecure.example.com/bad.zip",
                      "sha256": "$shaJs"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val index = MarketIndexParser.parse(json)
        assertEquals(2, index.entries.size)

        val pomodoro = index.entries[0]
        assertEquals("js-v1", pomodoro.type)
        assertEquals("beta", pomodoro.channel)
        assertEquals("", pomodoro.download)
        assertEquals(listOf("ui.render"), pomodoro.requiredCapabilities)
        assertEquals(listOf("timer.bg"), pomodoro.optionalCapabilities)
        assertEquals(2, pomodoro.artifacts.size)
        assertEquals(shaDex, pomodoro.artifacts[0].sha256)
        assertEquals(listOf("https://mirror.example.com/dex.zip"), pomodoro.artifacts[0].mirrors)
        assertEquals(listOf("ui.render"), pomodoro.artifacts[0].requiredCapabilities)
        assertEquals("js-v1", pomodoro.artifacts[1].runtime)
        assertEquals("harmonyos", pomodoro.artifacts[1].platform)
        assertEquals(listOf("ui.render", "js.v1"), pomodoro.artifacts[1].requiredCapabilities)
        assertEquals(pomodoro.artifacts, pomodoro.effectiveArtifacts())

        val declarative = index.entries[1]
        assertEquals("declarative", declarative.type)
        assertEquals("stable", declarative.channel)
        assertEquals("declarative", declarative.effectiveArtifacts().single().runtime)
    }

    @Test
    fun legacyEntryPreservesTypeAndSynthesizesArtifact() {
        val sha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val dex = MarketEntry(
            id = "legacy.dex",
            name = "Legacy Dex",
            summary = "s",
            isWeb = false,
            version = "1.0.0",
            author = "a",
            download = "https://example.com/dex.zip",
            sha256 = sha,
            minAppVersionCode = 105,
        )
        val web = dex.copy(id = "legacy.web", isWeb = true)
        val webUi = dex.copy(id = "legacy.webui", isWeb = false, isWebUi = true)
        val js = dex.copy(id = "legacy.js", rawType = "js")

        assertEquals("dex", dex.type)
        assertEquals("web", web.type)
        assertEquals("web-ui", webUi.type)
        assertEquals("js", js.type)

        assertEquals("dex", dex.effectiveArtifacts().single().runtime)
        assertEquals(105, dex.effectiveArtifacts().single().minHostVersionCode)
        assertEquals("web", web.effectiveArtifacts().single().runtime)
        assertEquals("web-ui", webUi.effectiveArtifacts().single().runtime)
        assertEquals("js-v1", js.effectiveArtifacts().single().runtime)
    }
}
