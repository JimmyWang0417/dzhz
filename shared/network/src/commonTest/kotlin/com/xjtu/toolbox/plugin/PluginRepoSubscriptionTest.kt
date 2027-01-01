package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.KeyValueStore
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginRepoSubscriptionTest {
    @Test
    fun filtersSpecialUseResolverResultsIncludingTranslatedIpv4() {
        fun bytes(vararg parts: Int) = ByteArray(parts.size) { parts[it].toByte() }
        val mapped = ByteArray(10) + bytes(255, 255)
        val nat64 = bytes(0, 100, 255, 155) + ByteArray(8)
        for (prefix in listOf(ByteArray(0), mapped, nat64)) {
            assertTrue(PluginRepoUrlParser.isPublicAddress(prefix + bytes(1, 1, 1, 1)))
            assertFalse(PluginRepoUrlParser.isPublicAddress(prefix + bytes(10, 0, 0, 1)))
            assertFalse(PluginRepoUrlParser.isPublicAddress(prefix + bytes(100, 127, 0, 1)))
            assertFalse(PluginRepoUrlParser.isPublicAddress(prefix + bytes(169, 254, 0, 1)))
        }
        assertFalse(PluginRepoUrlParser.isPublicAddress(ByteArray(5)))
        assertFalse(PluginRepoUrlParser.isPublicAddress(bytes(0x20, 1, 13, 184) + ByteArray(12)))
        assertFalse(PluginRepoUrlParser.isPublicAddress(bytes(0xfd) + ByteArray(15)))
        assertTrue(PluginRepoUrlParser.isPublicAddress(bytes(0x26, 6, 0x47, 0) + ByteArray(12)))
    }

    private val shaV1 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val shaV2 = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    private val shaBeta = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"

    private val androidEnv = PluginHostEnvironment(
        platform = "android",
        supportedRuntimes = setOf("dex", "js-v1"),
        hostVersionCode = 120,
        supportedCapabilities = setOf("ui.render"),
    )

    private val harmonyEnv = PluginHostEnvironment(
        platform = "harmonyos",
        supportedRuntimes = setOf("js-v1"),
        hostVersionCode = 120,
        supportedCapabilities = setOf("ui.render"),
    )

    private class InMemoryKeyValueStore : KeyValueStore {
        private val data = linkedMapOf<String, Any?>()
        override fun getString(key: String): String? = data[key] as? String
        override fun putString(key: String, value: String?) {
            if (value == null) data.remove(key) else data[key] = value
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = data[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { data[key] = value }
        override fun getInt(key: String, default: Int): Int = data[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { data[key] = value }
        override fun getStringSet(key: String): Set<String>? {
            @Suppress("UNCHECKED_CAST")
            return data[key] as? Set<String>
        }
        override fun putStringSet(key: String, value: Set<String>) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
        override fun contains(key: String): Boolean = key in data
        override fun keys(): Set<String> = data.keys.toSet()
        override fun clear() { data.clear() }
    }

    @Test
    fun parsesAllFourForgesIncludingNestedGitLabSubgroup() {
        val gh = PluginRepoUrlParser.parse("https://github.com/xjtu-dzhz/dzhz-plugin-template/releases/tag/v1.0.0?tab=1#top")
        assertEquals(RepoForge.GITHUB, gh.forge)
        assertEquals("xjtu-dzhz/dzhz-plugin-template", gh.projectPath)
        assertEquals("https://github.com/xjtu-dzhz/dzhz-plugin-template", gh.canonicalUrl)
        assertEquals(
            "https://api.github.com/repos/xjtu-dzhz/dzhz-plugin-template/releases?per_page=15",
            PluginRepoAdapters.releasesApiUrl(gh),
        )

        val gitee = PluginRepoUrlParser.parse("https://gitee.com/alice/my-plugin.git/")
        assertEquals(RepoForge.GITEE, gitee.forge)
        assertEquals("alice/my-plugin", gitee.projectPath)
        assertEquals(
            "https://gitee.com/api/v5/repos/alice/my-plugin/releases?per_page=15",
            PluginRepoAdapters.releasesApiUrl(gitee),
        )

        val gitcode = PluginRepoUrlParser.parse("https://gitcode.com/alice/my-plugin/tree/main/src")
        assertEquals(RepoForge.GITCODE, gitcode.forge)
        assertEquals("alice/my-plugin", gitcode.projectPath)
        assertEquals(
            "https://api.gitcode.com/api/v5/repos/alice/my-plugin/releases?per_page=15",
            PluginRepoAdapters.releasesApiUrl(gitcode),
        )

        val gitlab = PluginRepoUrlParser.parse("https://gitlab.com/xjtu/clubs/dzhz/pomodoro/-/releases/v1.0.0")
        assertEquals(RepoForge.GITLAB, gitlab.forge)
        assertEquals("xjtu/clubs/dzhz/pomodoro", gitlab.projectPath)
        assertEquals("https://gitlab.com/xjtu/clubs/dzhz/pomodoro", gitlab.canonicalUrl)
        assertEquals(
            "https://gitlab.com/api/v4/projects/xjtu%2Fclubs%2Fdzhz%2Fpomodoro/releases?per_page=15",
            PluginRepoAdapters.releasesApiUrl(gitlab),
        )
    }

    @Test
    fun parsesCustomForgesSelfHostedGitLabCodebergAndDirectManifest() {
        val codeberg = PluginRepoUrlParser.parse("https://codeberg.org/dzhz/pomodoro")
        assertEquals(RepoForge.CODEBERG, codeberg.forge)
        assertEquals(RepoApiProtocol.GITEA_V1, codeberg.protocol)
        assertEquals("https://codeberg.org/api/v1/repos/dzhz/pomodoro/releases?limit=15", PluginRepoAdapters.releasesApiUrl(codeberg))

        val selfHostedGitLab = PluginRepoUrlParser.parse("https://git.xjtu.edu.cn/clubs/dzhz/pomodoro/-/releases/v1.0.0")
        assertEquals(RepoForge.CUSTOM_FORGE, selfHostedGitLab.forge)
        assertEquals(RepoApiProtocol.AUTO, selfHostedGitLab.protocol)
        assertEquals("clubs/dzhz/pomodoro", selfHostedGitLab.projectPath)
        assertEquals("git.xjtu.edu.cn", selfHostedGitLab.displayBadge)
        assertEquals(
            "https://git.xjtu.edu.cn/api/v4/projects/clubs%2Fdzhz%2Fpomodoro/releases?per_page=15",
            PluginRepoAdapters.candidateEndpoints(selfHostedGitLab).first().url,
        )

        val direct = PluginRepoUrlParser.parse("https://plugins.example.org/dzhz/dzhz.plugin-release.json")
        assertEquals(RepoForge.DIRECT_MANIFEST, direct.forge)
        assertEquals(RepoApiProtocol.DIRECT_MANIFEST, direct.protocol)
        assertEquals("https://plugins.example.org/dzhz/dzhz.plugin-release.json", PluginRepoAdapters.releasesApiUrl(direct))
    }

    @Test
    fun autoProbesSelfHostedForgejoAndDirectManifest() = runTest {
        val target = PluginRepoUrlParser.parse("https://forge.example.org/dzhz/pomodoro")
        val manifest = releaseManifestJson("1.2.0", 120, "stable", shaV1)
        val discovered = PluginRepoAdapters.discoverLatest(target, trackBeta = false, env = harmonyEnv) { url, _ ->
            when (url) {
                "https://forge.example.org/api/v1/repos/dzhz/pomodoro/releases?limit=15" ->
                    singleReleaseJson("v1.2.0", "https://forge.example.org/dzhz/pomodoro/releases/download/v1.2.0/dzhz.plugin-release.json")
                "https://forge.example.org/dzhz/pomodoro/releases/download/v1.2.0/dzhz.plugin-release.json" -> manifest
                else -> throw IOException("404: $url")
            }
        }
        assertEquals("v1.2.0", discovered.releaseTag)
        assertEquals(120, discovered.entry.versionCode)

        val directTarget = PluginRepoUrlParser.parse("https://plugins.example.org/dzhz/dzhz.plugin-release.json")
        val directFound = PluginRepoAdapters.discoverLatest(directTarget, trackBeta = false, env = harmonyEnv) { url, _ ->
            assertEquals("https://plugins.example.org/dzhz/dzhz.plugin-release.json", url)
            manifest
        }
        assertEquals("v1.2.0", directFound.releaseTag)
    }

    @Test
    fun rejectsUnsafeOrSsrfUrls() {
        val invalidUrls = listOf(
            "",
            "   ",
            "http://github.com/owner/repo",
            "ftp://github.com/owner/repo",
            "github.com/owner/repo",
            "https://user:pass@github.com/owner/repo",
            "https://localhost/owner/repo",
            "https://sub.localhost/owner/repo",
            "https://localhost./owner/repo",
            "https://foo.local/owner/repo",
            "https://foo.internal/owner/repo",
            "https://singlelabel/owner/repo",
            "https://127.0.0.1/owner/repo",
            "https://127.0.0.1./owner/repo",
            "https://127.0.0.0x1/owner/repo",
            "https://0x7f.0.0.1/owner/repo",
            "https://0177.0.0.1/owner/repo",
            "https://127.1/owner/repo",
            "https://2130706433/owner/repo",
            "https://0.0.0.0/owner/repo",
            "https://10.0.0.1/owner/repo",
            "https://172.16.5.4/owner/repo",
            "https://192.0.0.1/owner/repo",
            "https://192.0.2.1/owner/repo",
            "https://192.168.1.1/owner/repo",
            "https://198.18.0.1/owner/repo",
            "https://198.51.100.1/owner/repo",
            "https://203.0.113.1/owner/repo",
            "https://224.0.0.1/owner/repo",
            "https://169.254.169.254/owner/repo",
            "https://100.64.0.1/owner/repo",
            "https://[::]/owner/repo",
            "https://[::1]/owner/repo",
            "https://[::ffff:127.0.0.1]/owner/repo",
            "https://[::ffff:7f00:1]/owner/repo",
            "https://[0:0:0:0:0:ffff:169.254.169.254]/owner/repo",
            "https://[fe80::1]/owner/repo",
            "https://[fc00::1]/owner/repo",
            "https://[ff00::1]/owner/repo",
            "https://[2001:db8::1]/owner/repo",
            "https://[64:ff9b::127.0.0.1]/owner/repo",
            "https://github.com/only-owner",
            "https://github.com/owner/../evil",
            "https://github.com/owner/%2e%2e/evil",
            "https://github.com:8443/owner/repo",
            "https://github.com:0443/owner/repo",
            "https://github.com\\@evil.example/owner/repo",
        )
        for (url in invalidUrls) {
            assertNull(PluginRepoUrlParser.parseOrNull(url), "Should reject: $url")
            assertFailsWith<IllegalArgumentException>("Should throw for: $url") {
                PluginRepoUrlParser.parse(url)
            }
        }
        // Valid public DNS labels resembling hex (e.g. .de / .be) remain accepted.
        assertEquals("f1.de", PluginRepoUrlParser.parse("https://f1.de/alice/plugin").host)
        assertEquals("123.example.com", PluginRepoUrlParser.parse("https://123.example.com/alice/plugin").host)
    }

    @Test
    fun releaseManifestAndMarketIndexEnforceStrictSsrfOnDownloadAndMirrors() {
        val unsafeHosts = listOf(
            "https://127.0.0.1/p.zip",
            "https://127.0.0.0x1/p.zip",
            "https://0177.0.0.1/p.zip",
            "https://127.1/p.zip",
            "https://2130706433/p.zip",
            "https://169.254.169.254/p.zip",
            "https://10.0.0.1/p.zip",
            "https://172.16.0.1/p.zip",
            "https://192.168.1.1/p.zip",
            "https://100.64.0.1/p.zip",
            "https://[::1]/p.zip",
            "https://[::ffff:127.0.0.1]/p.zip",
            "https://[::ffff:169.254.169.254]/p.zip",
            "https://localhost/p.zip",
            "http://example.com/p.zip",
            "https://user:pass@example.com/p.zip",
            "https://example.com:8443/p.zip",
        )
        for (badUrl in unsafeHosts) {
            val manifestWithBadDownload = """
                {
                  "schema": 1,
                  "id": "top.dzhz.plugin.ssrf",
                  "name": "SSRF",
                  "version": "1.0.0",
                  "versionCode": 1,
                  "type": "js-v1",
                  "download": "$badUrl",
                  "sha256": "$shaV1"
                }
            """.trimIndent()
            assertFailsWith<IllegalArgumentException>("Manifest download should reject: $badUrl") {
                PluginReleaseManifestParser.parse(manifestWithBadDownload)
            }

            val manifestWithBadMirror = """
                {
                  "schema": 1,
                  "id": "top.dzhz.plugin.ssrf",
                  "name": "SSRF",
                  "version": "1.0.0",
                  "versionCode": 1,
                  "type": "js-v1",
                  "download": "https://cdn.example.com/ok.zip",
                  "mirrors": ["$badUrl", "https://mirror.example.com/ok.zip"],
                  "notesUrl": "$badUrl",
                  "sha256": "$shaV1",
                  "artifacts": [
                    {
                      "platform": "all",
                      "runtime": "js-v1",
                      "download": "$badUrl",
                      "sha256": "$shaV1"
                    },
                    {
                      "platform": "all",
                      "runtime": "js-v1",
                      "download": "https://cdn.example.com/ok.zip",
                      "mirrors": ["$badUrl", "https://mirror.example.com/ok.zip"],
                      "sha256": "$shaV1"
                    }
                  ]
                }
            """.trimIndent()
            val parsed = PluginReleaseManifestParser.parse(manifestWithBadMirror)
            assertEquals(listOf("https://mirror.example.com/ok.zip"), parsed.mirrors, "Manifest mirror should drop: $badUrl")
            assertEquals("", parsed.notesUrl, "Manifest notesUrl should drop: $badUrl")
            assertEquals(1, parsed.artifacts.size, "Manifest artifact download should drop: $badUrl")
            assertEquals(
                listOf("https://mirror.example.com/ok.zip"),
                parsed.artifacts.single().mirrors,
                "Manifest artifact mirror should drop: $badUrl",
            )

            val indexJson = """
                {
                  "schema": 1,
                  "plugins": [
                    {
                      "id": "bad.download",
                      "name": "Bad",
                      "type": "web",
                      "download": "$badUrl"
                    },
                    {
                      "id": "good.with.bad.mirror",
                      "name": "Good",
                      "type": "web",
                      "download": "https://cdn.example.com/ok.zip",
                      "mirrors": ["$badUrl", "https://mirror.example.com/ok.zip"],
                      "notesUrl": "$badUrl"
                    }
                  ]
                }
            """.trimIndent()
            val idx = MarketIndexParser.parse(indexJson)
            assertEquals(listOf("good.with.bad.mirror"), idx.entries.map { it.id }, "Index download should drop: $badUrl")
            assertEquals(listOf("https://mirror.example.com/ok.zip"), idx.entries.single().mirrors)
            assertEquals("", idx.entries.single().notesUrl)
        }
    }

    @Test
    fun semVerOrderingMatchesContributingRules() {
        val ordered = listOf(
            "1.0.0-beta.1",
            "1.0.0-beta.2",
            "1.0.0-beta.10",
            "1.0.0",
            "1.0.1-beta.1",
            "1.0.1",
        )
        for (i in 0 until ordered.lastIndex) {
            assertTrue(
                PluginSemVer.compare(ordered[i], ordered[i + 1]) < 0,
                "Expected ${ordered[i]} < ${ordered[i + 1]}",
            )
        }
        assertEquals(0, PluginSemVer.compare("v1.0.0", "1.0.0"))
        assertTrue(PluginSemVer.isPrereleaseTag("v1.0.1-beta.1"))
        assertTrue(PluginSemVer.isPrereleaseTag("1.0.0-dev.3"))
        assertTrue(PluginSemVer.isPrereleaseTag("1.0.0-rc.1"))
        assertTrue(!PluginSemVer.isPrereleaseTag("v1.0.0"))
    }

    @Test
    fun parsesGitLabReleasesAndFiltersStableVsBeta() = runTest {
        val gitlabReleasesJson = """
            [
              {
                "tag_name": "v1.0.1-beta.1",
                "name": "Beta 1",
                "description": "Beta notes",
                "upcoming_release": true,
                "released_at": "2026-12-02T00:00:00Z",
                "_links": {"self": "https://gitlab.com/xjtu/clubs/dzhz/pomodoro/-/releases/v1.0.1-beta.1"},
                "assets": {
                  "links": [
                    {
                      "name": "dzhz.plugin-release.json",
                      "direct_asset_url": "https://gitlab.com/assets/beta/dzhz.plugin-release.json"
                    }
                  ]
                }
              },
              {
                "tag_name": "v1.0.0",
                "name": "Stable 1.0.0",
                "description": "Stable notes",
                "upcoming_release": false,
                "released_at": "2026-12-01T00:00:00Z",
                "_links": {"self": "https://gitlab.com/xjtu/clubs/dzhz/pomodoro/-/releases/v1.0.0"},
                "assets": {
                  "links": [
                    {
                      "name": "dzhz.plugin-release.json",
                      "direct_asset_url": "https://gitlab.com/assets/stable/dzhz.plugin-release.json"
                    }
                  ]
                }
              }
            ]
        """.trimIndent()
        val stableManifest = releaseManifestJson("1.0.0", 100, "stable", shaV1)
        val betaManifest = releaseManifestJson("1.0.1-beta.1", 101, "beta", shaBeta)

        val responses = mapOf(
            "https://gitlab.com/api/v4/projects/xjtu%2Fclubs%2Fdzhz%2Fpomodoro/releases?per_page=15" to gitlabReleasesJson,
            "https://gitlab.com/assets/stable/dzhz.plugin-release.json" to stableManifest,
            "https://gitlab.com/assets/beta/dzhz.plugin-release.json" to betaManifest,
        )
        val store = PluginSubscriptionStore(
            store = InMemoryKeyValueStore(),
            fetchJson = { url, _ -> responses[url] ?: error("Unexpected URL: $url") },
            clockMs = { 1000L },
        )

        val stablePreview = store.previewRepository(
            "https://gitlab.com/xjtu/clubs/dzhz/pomodoro",
            trackBeta = false,
            env = harmonyEnv,
        )
        assertEquals("v1.0.0", stablePreview.releaseTag)
        assertEquals(100, stablePreview.entry.versionCode)
        assertIs<ArtifactSelectionResult.Selected>(stablePreview.selection)

        val sub = store.subscribe(stablePreview)
        // Re-subscribing to same canonicalUrl deduplicates.
        val deduped = store.subscribe(stablePreview)
        assertEquals(sub.id, deduped.id)
        assertEquals(1, store.subscriptions().size)

        store.setBetaChannel(sub.id, true)
        val refreshedBeta = store.refreshOne(sub.id, harmonyEnv)
        assertEquals("v1.0.1-beta.1", refreshedBeta.releaseTag)
        assertEquals(101, refreshedBeta.cachedEntry?.versionCode)
    }

    @Test
    fun fallbackUsesSha256SumsAndSidecarAndRejectsMissingChecksums() = runTest {
        val releasesWithSums = """
            [
              {
                "tag_name": "v1.0.0",
                "name": "Initial",
                "body": "<!-- versionCode: 42 -->\nRelease notes",
                "html_url": "https://github.com/alice/tool/releases/tag/v1.0.0",
                "prerelease": false,
                "draft": false,
                "assets": [
                  {"name": "tool-js-v1.zip", "browser_download_url": "https://github.com/alice/tool/releases/download/v1.0.0/tool-js-v1.zip", "size": 500},
                  {"name": "tool-android.zip", "browser_download_url": "https://github.com/alice/tool/releases/download/v1.0.0/tool-android.zip", "size": 800},
                  {"name": "SHA256SUMS", "browser_download_url": "https://github.com/alice/tool/releases/download/v1.0.0/SHA256SUMS"},
                  {"name": "tool-android.zip.sha256", "browser_download_url": "https://github.com/alice/tool/releases/download/v1.0.0/tool-android.zip.sha256"}
                ]
              }
            ]
        """.trimIndent()
        val sumsText = "${shaV1.uppercase()}  tool-js-v1.zip\n"
        val sidecarText = "$shaV2 *tool-android.zip\n"

        val target = PluginRepoUrlParser.parse("https://github.com/alice/tool")
        val discovered = PluginRepoAdapters.discoverLatest(target, trackBeta = false, env = androidEnv) { url, _ ->
            when (url) {
                "https://api.github.com/repos/alice/tool/releases?per_page=15" -> releasesWithSums
                "https://github.com/alice/tool/releases/download/v1.0.0/SHA256SUMS" -> sumsText
                "https://github.com/alice/tool/releases/download/v1.0.0/tool-android.zip.sha256" -> sidecarText
                else -> error("Unexpected URL: $url")
            }
        }
        assertEquals(42, discovered.entry.versionCode)
        assertEquals(2, discovered.entry.artifacts.size)
        val selected = assertIs<ArtifactSelectionResult.Selected>(discovered.selection)
        assertEquals("dex", selected.artifact.runtime)
        assertEquals(shaV2, selected.artifact.sha256)

        val noChecksumReleases = """
            [
              {
                "tag_name": "v1.0.0",
                "name": "NoChecksum",
                "body": "",
                "html_url": "https://github.com/alice/tool/releases/tag/v1.0.0",
                "prerelease": false,
                "draft": false,
                "assets": [
                  {"name": "tool-js-v1.zip", "browser_download_url": "https://github.com/alice/tool/releases/download/v1.0.0/tool-js-v1.zip", "size": 500}
                ]
              }
            ]
        """.trimIndent()
        assertFailsWith<IOException> {
            PluginRepoAdapters.discoverLatest(target, trackBeta = false, env = harmonyEnv) { _, _ -> noChecksumReleases }
        }
    }

    @Test
    fun sourcePinningResilienceConsecutiveReleasesAndUnsubscribe() = runTest {
        val kv = InMemoryKeyValueStore()
        var currentTime = 100L
        var repoAReleaseJson = singleReleaseJson("v1.0.0", "https://github.com/alice/pomodoro/releases/download/v1.0.0/dzhz.plugin-release.json")
        var repoAManifestJson = releaseManifestJson("1.0.0", 100, "stable", shaV1)
        var failRepoB = false

        val store = PluginSubscriptionStore(
            store = kv,
            fetchJson = { url, _ ->
                when (url) {
                    "https://api.github.com/repos/alice/pomodoro/releases?per_page=15" -> repoAReleaseJson
                    "https://github.com/alice/pomodoro/releases/download/v1.0.0/dzhz.plugin-release.json" -> repoAManifestJson
                    "https://github.com/alice/pomodoro/releases/download/v2.0.0/dzhz.plugin-release.json" -> repoAManifestJson
                    "https://gitee.com/api/v5/repos/bob/broken/releases?per_page=15" -> {
                        if (failRepoB) throw IOException("network timeout")
                        singleReleaseJson("v1.0.0", "https://gitee.com/bob/broken/releases/download/v1.0.0/dzhz.plugin-release.json")
                    }
                    "https://gitee.com/bob/broken/releases/download/v1.0.0/dzhz.plugin-release.json" ->
                        releaseManifestJson("1.0.0", 100, "stable", shaV1, id = "top.dzhz.plugin.broken")
                    else -> error("Unexpected URL: $url")
                }
            },
            clockMs = { ++currentTime },
        )

        val previewA = store.previewRepository("https://github.com/alice/pomodoro", false, androidEnv)
        val subA = store.subscribe(previewA)
        val previewB = store.previewRepository("https://gitee.com/bob/broken", false, androidEnv)
        val subB = store.subscribe(previewB)

        val pinnedSource = PluginUpdateSource.RepoSubscription(subA.id, subA.target.canonicalUrl)
        store.bindPluginSource("top.dzhz.plugin.pomodoro", pinnedSource)

        // Market has a higher versionCode (999), but plugin is strictly pinned to subA (100).
        val higherMarketEntry = MarketEntry(
            id = "top.dzhz.plugin.pomodoro",
            name = "Pomodoro",
            summary = "Market",
            isWeb = false,
            version = "9.9.9",
            author = "Market",
            versionCode = 999,
            download = "https://dzhz.top/pomodoro-999.zip",
            sha256 = shaV2,
        )
        assertIs<UpdateResolution.UpToDate>(
            store.resolveUpdateCandidate("top.dzhz.plugin.pomodoro", 100, "signer-abc", listOf(higherMarketEntry), androidEnv),
        )

        // Consecutive release v1 -> v2 on subA; repoB fails concurrently without blocking subA or wiping repoB cache.
        repoAReleaseJson = singleReleaseJson("v2.0.0", "https://github.com/alice/pomodoro/releases/download/v2.0.0/dzhz.plugin-release.json")
        repoAManifestJson = releaseManifestJson("2.0.0", 200, "stable", shaV2)
        failRepoB = true

        val refreshedAll = store.refreshAll(androidEnv)
        val refreshedA = refreshedAll.first { it.id == subA.id }
        val refreshedB = refreshedAll.first { it.id == subB.id }
        assertEquals("v2.0.0", refreshedA.releaseTag)
        assertNull(refreshedA.lastError)
        assertNotNull(refreshedB.lastError)
        assertEquals(100, refreshedB.cachedEntry?.versionCode)

        val available = assertIs<UpdateResolution.UpdateAvailable>(
            store.resolveUpdateCandidate("top.dzhz.plugin.pomodoro", 100, "signer-abc", listOf(higherMarketEntry), androidEnv),
        )
        assertEquals(pinnedSource, available.source)
        assertEquals(200, available.entry.versionCode)
        assertEquals(shaV2, available.artifact.sha256)

        // Switch back to Market -> now Market's 999 entry wins.
        store.switchPluginSource("top.dzhz.plugin.pomodoro", PluginUpdateSource.Market)
        val fromMarket = assertIs<UpdateResolution.UpdateAvailable>(
            store.resolveUpdateCandidate("top.dzhz.plugin.pomodoro", 100, "signer-abc", listOf(higherMarketEntry), androidEnv),
        )
        assertEquals(PluginUpdateSource.Market, fromMarket.source)
        assertEquals(999, fromMarket.entry.versionCode)

        // Unsubscribing clears subscription and binding to it, preserving unrelated subscriptions.
        store.bindPluginSource("top.dzhz.plugin.pomodoro", pinnedSource)
        store.unsubscribe(subA.id)
        assertEquals(listOf(subB.id), store.subscriptions().map { it.id })
        assertNull(store.sourceBindings()["top.dzhz.plugin.pomodoro"])
    }

    @Test
    fun parsesKnownHostRepoEndingInJsonAndValidatesRedirects() {
        val ghJsonRepo = PluginRepoUrlParser.parse("https://github.com/alice/plugin.json")
        assertEquals(RepoForge.GITHUB, ghJsonRepo.forge)
        assertEquals(RepoApiProtocol.GITHUB_REST, ghJsonRepo.protocol)
        assertEquals("alice/plugin.json", ghJsonRepo.projectPath)
        assertEquals("https://github.com/alice/plugin.json", ghJsonRepo.canonicalUrl)

        val singleSegmentJson = PluginRepoUrlParser.parse("https://github.com/index.json")
        assertEquals(RepoForge.DIRECT_MANIFEST, singleSegmentJson.forge)

        val multiSegmentJson = PluginRepoUrlParser.parse("https://gitlab.com/group/sub/plugin.json")
        assertEquals(RepoForge.DIRECT_MANIFEST, multiSegmentJson.forge)

        val staticHostJson = PluginRepoUrlParser.parse("https://plugins.example.org/alice/plugin.json")
        assertEquals(RepoForge.DIRECT_MANIFEST, staticHostJson.forge)

        assertEquals(
            "https://example.org/v1/manifest.json",
            PluginRepoUrlParser.requireSafePublicHttpsUrl(" https://example.org/v1/manifest.json "),
        )
        assertFailsWith<IllegalArgumentException> {
            PluginRepoUrlParser.requireSafePublicHttpsUrl("https://127.0.0.1/manifest.json")
        }
        assertFailsWith<IllegalArgumentException> {
            PluginRepoUrlParser.requireSafePublicHttpsUrl("http://example.org/manifest.json")
        }

        val base = "https://example.org/dir/sub/current.json"
        assertEquals(
            "https://cdn.example.org/v2/next.json",
            PluginRepoUrlParser.resolveRedirectHttpsUrl(base, "https://cdn.example.org/v2/next.json"),
        )
        assertEquals(
            "https://example.org/dir/next.json?token=1:2",
            PluginRepoUrlParser.resolveRedirectHttpsUrl(base, "../next.json?token=1:2"),
        )
        assertEquals(
            "https://example.org/root/next.json",
            PluginRepoUrlParser.resolveRedirectHttpsUrl(base, "/root/next.json"),
        )
        assertEquals(
            "https://cdn.example.org/rel.json",
            PluginRepoUrlParser.resolveRedirectHttpsUrl(base, "//cdn.example.org/rel.json"),
        )
        for (bad in listOf("http://example.org/a", "https://10.0.0.1/a", "javascript:alert(1)", "//192.168.1.1/a")) {
            assertFailsWith<IllegalArgumentException>("Should reject redirect: $bad") {
                PluginRepoUrlParser.resolveRedirectHttpsUrl(base, bad)
            }
        }
    }

    @Test
    fun directManifestRejectsBetaWhenDisabledAndPreservesCaseSensitiveIds() = runTest {
        val betaManifest = releaseManifestJson("2.0.0-beta.1", 200, "beta", shaBeta, id = "top.dzhz.plugin.beta")
        val stableUpper = releaseManifestJson("1.0.0", 100, "stable", shaV1, id = "top.dzhz.plugin.upper")
        val stableLower = releaseManifestJson("1.1.0", 110, "stable", shaV2, id = "top.dzhz.plugin.lower")

        val upperUrl = "https://plugins.example.org/Plugins/Feed.json"
        val lowerUrl = "https://plugins.example.org/plugins/feed.json"
        val betaUrl = "https://plugins.example.org/beta/dzhz.plugin-release.json"

        val responses = mapOf(
            upperUrl to stableUpper,
            lowerUrl to stableLower,
            betaUrl to betaManifest,
        )
        val store = PluginSubscriptionStore(
            store = InMemoryKeyValueStore(),
            fetchJson = { url, _ -> responses[url] ?: error("Unexpected URL: $url") },
            clockMs = { 500L },
        )

        assertFailsWith<IOException> {
            store.previewRepository(betaUrl, trackBeta = false, env = harmonyEnv)
        }
        val betaPreview = store.previewRepository(betaUrl, trackBeta = true, env = harmonyEnv)
        val betaSub = store.subscribe(betaPreview)
        assertEquals("beta", betaSub.cachedEntry?.channel)

        // Disabling beta clears any cached beta release metadata immediately.
        store.setBetaChannel(betaSub.id, false)
        val cleared = store.subscriptions().first { it.id == betaSub.id }
        assertNull(cleared.cachedEntry)
        assertEquals("", cleared.releaseTag)
        assertEquals("", cleared.availableReleaseNotes)
        assertEquals("", cleared.releaseUrl)

        // Distinct case on direct manifest paths produces distinct subscriptions.
        val subUpper = store.subscribe(store.previewRepository(upperUrl, false, harmonyEnv))
        val subLower = store.subscribe(store.previewRepository(lowerUrl, false, harmonyEnv))
        assertTrue(subUpper.id != subLower.id)
        assertEquals("plugins.example.org:Plugins/Feed.json", subUpper.id)
        assertEquals("plugins.example.org:plugins/feed.json", subLower.id)
    }

    @Test
    fun rejectsPluginIdMismatchUnsafeAssetUrlsAndZeroesMissingFallbackVersionCode() = runTest {
        var manifest = releaseManifestJson("1.0.0", 100, "stable", shaV1, id = "top.dzhz.plugin.expected")
        val manifestUrl = "https://plugins.example.org/feed/dzhz.plugin-release.json"
        val store = PluginSubscriptionStore(
            store = InMemoryKeyValueStore(),
            fetchJson = { url, _ ->
                if (url == manifestUrl) manifest else error("Unexpected URL: $url")
            },
            clockMs = { 1000L },
        )

        val preview = store.previewRepository(manifestUrl, false, androidEnv)
        val sub = store.subscribe(preview)
        store.bindPluginSource(
            "top.dzhz.plugin.expected",
            PluginUpdateSource.RepoSubscription(sub.id, sub.target.canonicalUrl),
        )

        // Bound plugin ID mismatch during refresh preserves cached entry and records lastError.
        manifest = releaseManifestJson("2.0.0", 200, "stable", shaV2, id = "top.dzhz.plugin.hijacked")
        val refreshed = store.refreshOne(sub.id, androidEnv)
        assertEquals("top.dzhz.plugin.expected", refreshed.cachedEntry?.id)
        assertEquals(100, refreshed.cachedEntry?.versionCode)
        assertEquals("plugin_id_mismatch:top.dzhz.plugin.hijacked", refreshed.lastError)

        // Unbound mismatched entry also blocks resolution.
        store.bindPluginSource(
            "top.dzhz.plugin.other",
            PluginUpdateSource.RepoSubscription(sub.id, sub.target.canonicalUrl),
        )
        val blocked = assertIs<UpdateResolution.Blocked>(
            store.resolveUpdateCandidate("top.dzhz.plugin.other", 1, "", emptyList(), androidEnv),
        )
        assertEquals("plugin_id_mismatch", blocked.reasonCode)

        // Unsafe private-IP asset URLs are filtered out and missing versionCode comment yields 0.
        val ghReleases = """
            [
              {
                "tag_name": "v2.0.0",
                "name": "NoComment",
                "body": "Notes without version code comment",
                "html_url": "https://github.com/alice/tool/releases/tag/v2.0.0",
                "prerelease": false,
                "draft": false,
                "assets": [
                  {"name": "tool-js-v1.zip", "browser_download_url": "https://github.com/alice/tool/releases/download/v2.0.0/tool-js-v1.zip", "size": 500},
                  {"name": "evil.zip", "browser_download_url": "https://127.0.0.1/evil.zip", "size": 100},
                  {"name": "SHA256SUMS", "browser_download_url": "https://github.com/alice/tool/releases/download/v2.0.0/SHA256SUMS"}
                ]
              }
            ]
        """.trimIndent()
        val parsedReleases = PluginRepoAdapters.parseReleases(RepoForge.GITHUB, ghReleases)
        assertEquals(listOf("tool-js-v1.zip", "SHA256SUMS"), parsedReleases.single().assets.map { it.name })

        val gitlabReleases = """
            [
              {
                "tag_name": "v2.0.0",
                "name": "GitLab",
                "description": "",
                "assets": {
                  "links": [
                    {"name": "bad.zip", "direct_asset_url": "https://192.168.1.5/bad.zip"},
                    {"name": "good.zip", "direct_asset_url": "https://gitlab.com/alice/tool/good.zip"}
                  ]
                }
              }
            ]
        """.trimIndent()
        assertEquals(
            listOf("good.zip"),
            PluginRepoAdapters.parseReleases(RepoForge.GITLAB, gitlabReleases).single().assets.map { it.name },
        )

        val target = PluginRepoUrlParser.parse("https://github.com/alice/tool")
        val discovered = PluginRepoAdapters.discoverLatest(target, false, harmonyEnv) { url, _ ->
            when (url) {
                "https://api.github.com/repos/alice/tool/releases?per_page=15" -> ghReleases
                "https://github.com/alice/tool/releases/download/v2.0.0/SHA256SUMS" -> "$shaV1  tool-js-v1.zip\n"
                else -> error("Unexpected URL: $url")
            }
        }
        assertEquals(0, discovered.entry.versionCode)
    }

    @Test
    fun placeholderIdSubscriptionAdoptsVerifiedPluginIdAndStillRejectsRealMismatch() = runTest {
        var releaseVersion = "v1.0.0"
        var releaseVersionCode = 10
        var includeManifest = false
        var manifestId = "top.dzhz.plugin.real"

        val store = PluginSubscriptionStore(
            store = InMemoryKeyValueStore(),
            fetchJson = { url, _ ->
                when (url) {
                    "https://api.github.com/repos/alice/nomanifest/releases?per_page=15" -> {
                        val manifestAsset = if (includeManifest) {
                            """{"name": "dzhz.plugin-release.json", "browser_download_url": "https://github.com/alice/nomanifest/releases/download/$releaseVersion/dzhz.plugin-release.json", "size": 256},"""
                        } else {
                            ""
                        }
                        """
                            [
                              {
                                "tag_name": "$releaseVersion",
                                "name": "Release $releaseVersion",
                                "body": "<!-- versionCode: $releaseVersionCode -->",
                                "html_url": "https://github.com/alice/nomanifest/releases/tag/$releaseVersion",
                                "prerelease": false,
                                "draft": false,
                                "assets": [
                                  $manifestAsset
                                  {"name": "tool-js-v1.zip", "browser_download_url": "https://github.com/alice/nomanifest/releases/download/$releaseVersion/tool-js-v1.zip", "size": 500},
                                  {"name": "SHA256SUMS", "browser_download_url": "https://github.com/alice/nomanifest/releases/download/$releaseVersion/SHA256SUMS"}
                                ]
                              }
                            ]
                        """.trimIndent()
                    }
                    "https://github.com/alice/nomanifest/releases/download/$releaseVersion/SHA256SUMS" ->
                        "$shaV1  tool-js-v1.zip\n"
                    "https://github.com/alice/nomanifest/releases/download/$releaseVersion/dzhz.plugin-release.json" ->
                        releaseManifestJson(releaseVersion.removePrefix("v"), releaseVersionCode, "stable", shaV2, id = manifestId)
                    else -> error("Unexpected URL: $url")
                }
            },
            clockMs = { 1000L },
        )

        val preview = store.previewRepository("https://github.com/alice/nomanifest", false, harmonyEnv)
        assertTrue(preview.usesPlaceholderId)
        val placeholderId = preview.entry.id
        assertEquals("repo.github_com.alice.nomanifest", placeholderId)

        val sub = store.subscribe(preview)
        assertTrue(sub.usesPlaceholderId)
        val repoSource = PluginUpdateSource.RepoSubscription(sub.id, sub.target.canonicalUrl)

        // First bind with verified archive ID adopts the real plugin ID and clears placeholder flag.
        store.bindPluginSource(placeholderId, repoSource)
        store.bindPluginSource("top.dzhz.plugin.real", repoSource)
        val adopted = store.subscriptions().single()
        assertEquals("top.dzhz.plugin.real", adopted.cachedEntry?.id)
        assertTrue(!adopted.usesPlaceholderId)
        assertNull(store.sourceBindings()[placeholderId])
        assertEquals(repoSource, store.sourceBindings()["top.dzhz.plugin.real"])

        // Next manifest-less release continues preserving the adopted real plugin ID.
        releaseVersion = "v1.1.0"
        releaseVersionCode = 11
        val refreshedFallback = store.refreshOne(sub.id, harmonyEnv)
        assertNull(refreshedFallback.lastError)
        assertEquals("top.dzhz.plugin.real", refreshedFallback.cachedEntry?.id)
        assertEquals(11, refreshedFallback.cachedEntry?.versionCode)
        val update = assertIs<UpdateResolution.UpdateAvailable>(
            store.resolveUpdateCandidate("top.dzhz.plugin.real", 10, "", emptyList(), harmonyEnv),
        )
        assertEquals(11, update.entry.versionCode)

        // Binding a second unrelated plugin ID must NOT overwrite the adopted real ID.
        store.bindPluginSource("top.dzhz.plugin.other", repoSource)
        val secondBlocked = assertIs<UpdateResolution.Blocked>(
            store.resolveUpdateCandidate("top.dzhz.plugin.other", 1, "", emptyList(), harmonyEnv),
        )
        assertEquals("plugin_id_mismatch", secondBlocked.reasonCode)

        // Once a real manifest arrives with a mismatched ID, it MUST be rejected.
        includeManifest = true
        manifestId = "top.dzhz.plugin.hijacked"
        releaseVersion = "v2.0.0"
        releaseVersionCode = 20
        val rejected = store.refreshOne(sub.id, harmonyEnv)
        assertEquals("plugin_id_mismatch:top.dzhz.plugin.hijacked", rejected.lastError)
        assertEquals("top.dzhz.plugin.real", rejected.cachedEntry?.id)
        assertEquals(11, rejected.cachedEntry?.versionCode)
    }

    @Test
    fun placeholderBindingMigratesWhenRealManifestAppears() = runTest {
        var includeManifest = false
        val store = PluginSubscriptionStore(
            store = InMemoryKeyValueStore(),
            fetchJson = { url, _ ->
                when (url) {
                    "https://api.github.com/repos/alice/migrate/releases?per_page=15" -> {
                        val manifestAsset = if (includeManifest) {
                            """{"name": "dzhz.plugin-release.json", "browser_download_url": "https://github.com/alice/migrate/releases/download/v2.0.0/dzhz.plugin-release.json", "size": 256},"""
                        } else {
                            ""
                        }
                        """
                            [
                              {
                                "tag_name": "${if (includeManifest) "v2.0.0" else "v1.0.0"}",
                                "name": "Release",
                                "body": "<!-- versionCode: ${if (includeManifest) 20 else 10} -->",
                                "html_url": "https://github.com/alice/migrate/releases/tag/v1.0.0",
                                "prerelease": false,
                                "draft": false,
                                "assets": [
                                  $manifestAsset
                                  {"name": "tool-js-v1.zip", "browser_download_url": "https://github.com/alice/migrate/releases/download/v1.0.0/tool-js-v1.zip", "size": 500},
                                  {"name": "SHA256SUMS", "browser_download_url": "https://github.com/alice/migrate/releases/download/v1.0.0/SHA256SUMS"}
                                ]
                              }
                            ]
                        """.trimIndent()
                    }
                    "https://github.com/alice/migrate/releases/download/v1.0.0/SHA256SUMS" ->
                        "$shaV1  tool-js-v1.zip\n"
                    "https://github.com/alice/migrate/releases/download/v2.0.0/dzhz.plugin-release.json" ->
                        releaseManifestJson("2.0.0", 20, "stable", shaV2, id = "top.dzhz.plugin.migrated")
                    else -> error("Unexpected URL: $url")
                }
            },
            clockMs = { 1000L },
        )

        val preview = store.previewRepository("https://github.com/alice/migrate", false, harmonyEnv)
        val sub = store.subscribe(preview)
        val placeholderId = sub.cachedEntry!!.id
        val source = PluginUpdateSource.RepoSubscription(sub.id, sub.target.canonicalUrl)
        store.bindPluginSource(placeholderId, source)

        includeManifest = true
        val refreshed = store.refreshOne(sub.id, harmonyEnv)
        assertNull(refreshed.lastError)
        assertTrue(!refreshed.usesPlaceholderId)
        assertEquals("top.dzhz.plugin.migrated", refreshed.cachedEntry?.id)
        assertNull(store.sourceBindings()[placeholderId])
        assertEquals(source, store.sourceBindings()["top.dzhz.plugin.migrated"])
    }

    private fun singleReleaseJson(tag: String, manifestUrl: String): String = """
        [
          {
            "tag_name": "$tag",
            "name": "Release $tag",
            "body": "Notes for $tag",
            "html_url": "https://example.com/releases/$tag",
            "prerelease": false,
            "draft": false,
            "published_at": "2026-12-01T00:00:00Z",
            "assets": [
              {"name": "dzhz.plugin-release.json", "browser_download_url": "$manifestUrl", "size": 512}
            ]
          }
        ]
    """.trimIndent()

    private fun releaseManifestJson(
        version: String,
        versionCode: Int,
        channel: String,
        sha256: String,
        id: String = "top.dzhz.plugin.pomodoro",
    ): String = """
        {
          "schema": 1,
          "id": "$id",
          "name": "Pomodoro",
          "version": "$version",
          "versionCode": $versionCode,
          "channel": "$channel",
          "type": "dex",
          "author": "Alice",
          "artifacts": [
            {
              "platform": "android",
              "runtime": "dex",
              "download": "https://example.com/pomodoro-dex-$version.zip",
              "sha256": "$sha256",
              "size": 1000
            },
            {
              "platform": "all",
              "runtime": "js-v1",
              "download": "https://example.com/pomodoro-js-$version.zip",
              "sha256": "$sha256",
              "size": 600
            }
          ]
        }
    """.trimIndent()
}
