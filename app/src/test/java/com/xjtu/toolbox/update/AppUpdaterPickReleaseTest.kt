package com.xjtu.toolbox.update

import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking
class AppUpdaterPickReleaseTest {

    private fun buildReleaseJson(
        tagName: String,
        name: String? = null,
        body: String = "",
        prerelease: Boolean = false,
        draft: Boolean = false,
        hasApk: Boolean = true,
        publishedAt: String? = null,
    ): JsonObject = buildJsonObject {
        put("tag_name", tagName)
        if (name != null) put("name", name)
        put("body", body)
        put("prerelease", prerelease)
        put("draft", draft)
        if (publishedAt != null) put("published_at", publishedAt)
        put("html_url", "https://github.com/releases/$tagName")
        putJsonArray("assets") {
            if (hasApk) addJsonObject {
                put("name", "app-preview.apk")
                put("browser_download_url", "https://github.com/download/$tagName/app.apk")
            }
        }
    }

    @Test
    fun pickRelease_previewDisabled_onlyReturnsFormal() {
        val releases = buildJsonArray {
            add(buildReleaseJson(tagName = "v4.9.7", name = "v4.9.7", prerelease = false))
            add(buildReleaseJson(tagName = "dev-1", name = "4.9.8-dev.1", prerelease = true))
        }

        val result = AppUpdater.pickRelease(
            releases = releases,
            currentVersion = "4.9.6",
            track = UpdateTrack.STABLE,
        )

        assertNotNull(result)
        assertEquals("4.9.7", result!!.version)
        assertFalse(result.isPreview)
    }

    @Test
    fun pickRelease_previewEnabled_returnsPreviewIfGreater() {
        val releases = buildJsonArray {
            add(buildReleaseJson(tagName = "v4.9.7", name = "v4.9.7", prerelease = false))
            add(buildReleaseJson(tagName = "v4.9.8-beta.1", name = "4.9.8-beta.1", prerelease = true))
        }

        val result = AppUpdater.pickRelease(
            releases = releases,
            currentVersion = "4.9.7",
            track = UpdateTrack.BETA,
        )

        assertNotNull(result)
        assertEquals("4.9.8-beta.1", result!!.version)
        assertTrue(result.isPreview)
    }

    @Test
    fun pickRelease_betaTrackSkipsDev_devTrackOnlyTakesDevApp() {
        val releases = buildJsonArray {
            add(buildReleaseJson(tagName = "v6.3.0", name = "v6.3.0", prerelease = false))
            // 同包名旧开发版（含过渡版）：主应用的包
            add(buildReleaseJson(tagName = "legacy-dev-transition", name = "6.3.1-dev.3", prerelease = true))
            // Dev 应用（#926）：name 带 Dev- 前缀，tag 仍是 vX.Y.Z-dev.N
            add(buildReleaseJson(tagName = "v6.3.1-dev.4", name = "Dev-6.3.1-dev.4", prerelease = true))
            add(buildReleaseJson(tagName = "v6.3.1-beta.1", name = "6.3.1-beta.1", prerelease = true))
        }

        // stable 只看正式版
        assertEquals("6.3.0", AppUpdater.pickRelease(releases, "6.3.0", UpdateTrack.STABLE)!!.version)

        // beta 两种 dev 都不收
        assertEquals("6.3.1-beta.1", AppUpdater.pickRelease(releases, "6.3.0", UpdateTrack.BETA)!!.version)

        // Dev 应用只收 Dev- 包，版本号去掉前缀；正式版、beta、旧开发版都是主应用的包，装上去是另一个应用
        val devPick = AppUpdater.pickRelease(releases, "6.3.1-dev.2", UpdateTrack.DEV)!!
        assertEquals("6.3.1-dev.4", devPick.version)
        assertTrue(devPick.isPreview)

        val noDevApp = buildJsonArray {
            add(buildReleaseJson(tagName = "v6.3.2", name = "v6.3.2", prerelease = false))
            add(buildReleaseJson(tagName = "legacy-dev-transition", name = "6.3.1-dev.3", prerelease = true))
        }
        assertNull(AppUpdater.pickRelease(noDevApp, "6.3.1-dev.2", UpdateTrack.DEV))
    }

    @Test
    fun devAppReleasesAreInvisibleToLegacyClients() {
        // 旧客户端把 name 整个当版本号：Dev- 前缀让核心号解析成 0，同包名旧开发版永远不会把 Dev 包当更新，
        // 只会收到过渡版（名字是正常的 X.Y.Z-dev.N）
        val legacyCurrent = "6.3.1-dev.2"
        assertTrue(com.xjtu.toolbox.bulletin.BulletinRules.compareVersions(legacyCurrent, "Dev-6.3.1-dev.40") > 0)
        assertTrue(com.xjtu.toolbox.bulletin.BulletinRules.compareVersions(legacyCurrent, "Dev-9.0.0-dev.1") > 0)
        assertTrue(com.xjtu.toolbox.bulletin.BulletinRules.compareVersions(legacyCurrent, "6.3.1-dev.3") < 0)
        // 名字里仍带 -dev.，旧测试版照旧当 dev 跳过
        assertTrue(AppUpdater.isDevPrerelease("Dev-6.3.1-dev.40", "v6.3.1-dev.40"))

        assertEquals("6.3.1-dev.4", AppUpdater.devAppVersion("Dev-6.3.1-dev.4"))
        assertNull(AppUpdater.devAppVersion("6.3.1-dev.4"))
        assertNull(AppUpdater.devAppVersion("Dev-"))
    }

    @Test
    fun trackIsBoundToPackage() {
        // 主应用：只能选正式版 / 测试版，同包名旧开发版留下的 dev 回到 beta
        assertEquals(listOf(UpdateTrack.STABLE, UpdateTrack.BETA), UpdateTrack.selectable(isDevApp = false))
        assertEquals(UpdateTrack.BETA, UpdateTrack.effective(UpdateTrack.DEV, isDevApp = false))
        assertEquals(UpdateTrack.STABLE, UpdateTrack.effective(UpdateTrack.STABLE, isDevApp = false))
        assertEquals(UpdateTrack.BETA, UpdateTrack.effective(UpdateTrack.BETA, isDevApp = false))
        // Dev 应用：固定开发版
        assertEquals(listOf(UpdateTrack.DEV), UpdateTrack.selectable(isDevApp = true))
        for (t in UpdateTrack.entries) assertEquals(UpdateTrack.DEV, UpdateTrack.effective(t, isDevApp = true))
    }

    @Test
    fun devTrackComparesDevBuildsBySequence() {
        fun info(version: String, isPreview: Boolean = true) = AppUpdateInfo(
            version = version,
            notes = "",
            downloadUrl = "https://example.com/$version.apk",
            releaseUrl = "https://example.com/$version",
            isPreview = isPreview,
        )

        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.9", info("6.3.1-dev.10"), UpdateTrack.DEV))
        assertFalse(AppUpdater.isNewerUpdate("6.3.1-dev.10", info("6.3.1-dev.9"), UpdateTrack.DEV))
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.9", info("6.3.2-dev.1"), UpdateTrack.DEV))
    }

    @Test
    fun versionCodeWinsWhenBothSidesHaveOne() {
        fun info(version: String, code: Int) = AppUpdateInfo(
            version = version,
            notes = "",
            downloadUrl = "https://example.com/$version.apk",
            releaseUrl = "https://example.com/$version",
            versionCode = code,
        )
        // 显示版本号给高后回调（6.6.6 → 6.5.1）：versionCode 更大就是更新
        assertTrue(AppUpdater.isNewerUpdate("6.6.6", info("6.5.1", 110), currentVersionCode = 109))
        // 版本名更高但 versionCode 更低：装不上，不提示
        assertFalse(AppUpdater.isNewerUpdate("6.5.0", info("6.6.0", 108), currentVersionCode = 109))
        // 同码：回退到版本名（同一核心版本内连续的预发布不改 versionCode）
        assertTrue(AppUpdater.isNewerUpdate("6.6.6-beta.1", info("6.6.6-beta.2", 109), currentVersionCode = 109))
        assertFalse(AppUpdater.isNewerUpdate("6.6.6-beta.2", info("6.6.6-beta.1", 109), currentVersionCode = 109))
        // 远端没给（历史 Release）或本机没有：回退到版本名
        assertTrue(AppUpdater.isNewerUpdate("6.5.0", info("6.6.0", 0), currentVersionCode = 109))
        assertFalse(AppUpdater.isNewerUpdate("6.6.0", info("6.5.0", 0), currentVersionCode = 109))
        assertTrue(AppUpdater.isNewerUpdate("6.5.0", info("6.6.0", 108), currentVersionCode = 0))
        // 过渡版（旧开发版同包名，名字 dev）→ 同码的 beta：dev < beta，照常提示
        assertTrue(AppUpdater.isNewerUpdate("6.6.6-dev.30", info("6.6.6-beta.5", 109), UpdateTrack.BETA, currentVersionCode = 109))
    }

    @Test
    fun releaseBodyCarriesVersionCode() {
        assertEquals(109, AppUpdater.parseVersionCode("说明\n\n<!-- versionCode: 109 -->"))
        assertEquals(110, AppUpdater.parseVersionCode("<!--versionCode:110-->"))
        assertEquals(0, AppUpdater.parseVersionCode("没有标记"))

        // GitHub 上挑最新：versionCode 不同就按它，版本名回调过也不影响
        val releases = buildJsonArray {
            add(buildReleaseJson(tagName = "v6.6.6", body = "<!-- versionCode: 109 -->"))
            add(buildReleaseJson(tagName = "v6.5.1", body = "<!-- versionCode: 110 -->"))
        }
        val picked = AppUpdater.pickRelease(releases, "6.6.6", UpdateTrack.STABLE)!!
        assertEquals("6.5.1", picked.version)
        assertEquals(110, picked.versionCode)
        // 带码的修复包（版本名回调到 6.5.1）、同名当前包、没带码的历史 Release 混在一起：
        // 不论 GitHub 返回顺序如何都选中修复包，且它算本机（6.6.6 / 109）的更新
        val fix = buildReleaseJson(tagName = "v6.5.1", body = "<!-- versionCode: 110 -->")
        val same = buildReleaseJson(tagName = "v6.6.6", body = "<!-- versionCode: 109 -->")
        val historic = buildReleaseJson(tagName = "v6.6.0")
        val orders = listOf(
            listOf(fix, same, historic), listOf(fix, historic, same), listOf(same, fix, historic),
            listOf(same, historic, fix), listOf(historic, fix, same), listOf(historic, same, fix),
        )
        for (ordered in orders) {
            val pick = AppUpdater.pickRelease(kotlinx.serialization.json.JsonArray(ordered), "6.6.6", UpdateTrack.STABLE)!!
            assertEquals("6.5.1", pick.version)
            assertTrue(AppUpdater.isNewerUpdate("6.6.6", pick, currentVersionCode = 109))
        }

        // 历史 Release 没有标记：仍按版本名
        val legacy = buildJsonArray {
            add(buildReleaseJson(tagName = "v6.3.0"))
            add(buildReleaseJson(tagName = "v6.2.0"))
        }
        assertEquals("6.3.0", AppUpdater.pickRelease(legacy, "6.2.0", UpdateTrack.STABLE)!!.version)
    }

    @Test
    fun devTrackComparesLocalBuildByCommitTime() {
        fun info(version: String, publishedAt: Long) = AppUpdateInfo(
            version = version,
            notes = "",
            downloadUrl = "https://example.com/$version.apk",
            releaseUrl = "https://example.com/$version",
            isPreview = true,
            publishedAtMillis = publishedAt,
        )
        val commit = 1_000_000L
        // 远端 dev 发布在本机提交之后：要提示（按语义号 local 会压过所有数字序号，以前永远检测不到）
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.local", info("6.3.1-dev.48", commit + 1), UpdateTrack.DEV, commit))
        // 发布在本机提交之前：本地已经更新，不提示
        assertFalse(AppUpdater.isNewerUpdate("6.3.1-dev.local", info("6.3.1-dev.47", commit - 1), UpdateTrack.DEV, commit))
        // 时间不明：宁可多提示一次
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.local", info("6.3.1-dev.47", 0), UpdateTrack.DEV, commit))
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.local", info("6.3.1-dev.47", commit + 1), UpdateTrack.DEV, 0))
        // 跨核心照常按核心号
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.local", info("6.3.2-dev.1", commit - 1), UpdateTrack.DEV, commit))
        assertFalse(AppUpdater.isNewerUpdate("6.3.1-dev.local", info("6.3.0-dev.9", commit + 1), UpdateTrack.DEV, commit))
        // 同核心正式版仍高于本地预发布
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.local", info("6.3.1", commit - 1).copy(isPreview = false), UpdateTrack.DEV, commit))
    }

    @Test
    fun pickRelease_previewEnabled_ignoresLegacyRolloutField() {
        // 旧 Release 说明里可能还留着 rollout: 0；新客户端不再按它分桶，开启预览就必须能收到。
        val releases = buildJsonArray {
            add(buildReleaseJson(tagName = "v4.9.8-beta.1", name = "4.9.8-beta.1", prerelease = true, body = "rollout: 0"))
        }

        val result = AppUpdater.pickRelease(
            releases = releases,
            currentVersion = "4.9.7",
            track = UpdateTrack.BETA,
        )

        assertNotNull(result)
        assertEquals("4.9.8-beta.1", result!!.version)
    }

    @Test
    fun sameBaseStableBeatsPreviewEvenIfPreviewPublishedLater() {
        val stable = buildReleaseJson("v6.3.0", publishedAt = "2026-11-30T12:27:30Z")
        val preview = buildReleaseJson("6.3.0-beta.4", "6.3.0-beta.4", prerelease = true, publishedAt = "2026-11-30T12:28:43Z")
        for (ordered in listOf(listOf(stable, preview), listOf(preview, stable))) {
            val picked = AppUpdater.pickRelease(kotlinx.serialization.json.JsonArray(ordered), "6.3.0-beta.4", UpdateTrack.BETA)!!
            assertEquals("6.3.0", picked.version)
            assertFalse(picked.isPreview)
            assertTrue(AppUpdater.isNewerUpdate("6.3.0-beta.4", picked))
            assertFalse(AppUpdater.isNewerUpdate("6.3.0", picked))
            assertFalse(AppUpdater.isNewerUpdate("6.3.1-beta.1", picked))
        }
        val previewInfo = AppUpdateInfo(
            version = "6.3.0-beta.4",
            notes = "",
            downloadUrl = "https://example.com/beta.apk",
            releaseUrl = "https://example.com/beta",
            isPreview = true,
        )
        assertFalse(AppUpdater.isNewerUpdate("6.3.0", previewInfo))
    }

    @Test
    fun pickRelease_skipsDraftAndMissingApkAndMissingName() {
        val releases = buildJsonArray {
            // Draft formal
            add(buildReleaseJson(tagName = "v4.9.9", draft = true))
            // Preview missing apk
            add(buildReleaseJson(tagName = "dev-2", name = "4.9.9-dev.2", prerelease = true, hasApk = false))
            // Preview missing name
            add(buildReleaseJson(tagName = "dev-3", name = null, prerelease = true))
            // Formal valid
            add(buildReleaseJson(tagName = "v4.9.7", name = "v4.9.7", prerelease = false))
        }

        val result = AppUpdater.pickRelease(
            releases = releases,
            currentVersion = "4.9.6",
            track = UpdateTrack.BETA,
        )

        assertNotNull(result)
        assertEquals("4.9.7", result!!.version)
    }

    private fun validManifestJson(): String = """
        {
          "schema": 1,
          "channel": "stable",
          "versionName": "5.2.2",
          "versionCode": 92,
          "apkUrl": "https://dzhz.zyxf.top/xjtu-toolbox/apk/5.2.2/app-release.apk",
          "mirrors": ["https://github.com/xjtu-dzhz/dzhz/releases/download/v5.2.2/app-release.apk"],
          "sha256": "${"a".repeat(64)}",
          "size": 6712345,
          "notes": "## test",
          "releaseUrl": "https://github.com/xjtu-dzhz/dzhz/releases/tag/v5.2.2",
          "publishedAt": "2026-10-23T12:00:00Z"
        }
    """.trimIndent()

    @Test
    fun manifestParses() {
        val manifest = AppUpdater.parseManifest(validManifestJson())
        assertNotNull(manifest)
        assertEquals("5.2.2", manifest!!.versionName)
        assertEquals(92, manifest.versionCode)
        assertEquals(1, manifest.mirrors.size)
    }

    private fun devManifest(): UpdateManifest {
        val version = "6.7.0-dev.10"
        val releases = "https://github.com/xjtu-dzhz/dzhz/releases"
        return AppUpdater.parseManifest(validManifestJson())!!.copy(
            channel = "dev", versionName = version, mirrors = emptyList(),
            apkUrl = "$releases/download/v$version/xjtu-toolbox-dev-$version.apk",
            releaseUrl = "$releases/tag/v$version",
        )
    }

    @Test
    fun devManifestUsesGithubApkWithoutCallingApi() = runBlocking {
        val manifest = devManifest()
        val published = java.time.Instant.parse(manifest.publishedAt).toEpochMilli()
        val info = AppUpdater.latestDev(manifest, published + 1) { throw AssertionError("不应查询 GitHub API") }
        assertEquals(manifest.versionName, info.version)
        assertEquals(manifest.versionCode, info.versionCode)
        assertEquals(manifest.sha256, info.sha256)
        assertEquals(manifest.apkUrl, info.downloadUrl)
        assertEquals(AppUpdater.CHANNEL_GITHUB, info.channel)
        assertTrue(info.isPreview)
    }

    @Test
    fun oldDevManifestChecksGithubButSurvivesRateLimits() = runBlocking {
        val dev = devManifest()
        val now = java.time.Instant.parse(dev.publishedAt).toEpochMilli() + 6 * 60 * 60 * 1000L
        val next = AppUpdateInfo("6.7.0-dev.11", "", "https://example.org/new.apk", "",
            sha256 = "b".repeat(64), versionCode = dev.versionCode)
        assertEquals(next, AppUpdater.latestDev(dev, now) { next })
        assertEquals(dev.versionName, AppUpdater.latestDev(dev, now) { error("服务器响应 403") }.version)
        assertEquals(dev.versionName, AppUpdater.latestDev(dev, now) { next.copy(version = "6.7.0-dev.9") }.version)
        assertEquals(next, AppUpdater.latestDev(dev.copy(publishedAt = ""), now) { next })
    }

    @Test
    fun devFallsBackToGithubForMissingOrWrongManifest() = runBlocking {
        val dev = devManifest()
        val fallback = AppUpdateInfo("6.7.0-dev.11", "", "", "")
        for (invalid in listOf(
            null, dev.copy(channel = "preview"), dev.copy(versionName = "6.7.0-beta.10"),
            dev.copy(apkUrl = dev.apkUrl.replace("toolbox-dev-", "toolbox-")),
            dev.copy(mirrors = listOf("https://example.org/app.apk")), dev.copy(versionCode = 0),
        )) {
            assertEquals(fallback, AppUpdater.latestDev(invalid) { fallback })
        }
    }

    @Test
    fun githubRateLimitIsDistinctFromOtherForbiddenResponses() {
        assertEquals("服务器响应 403", AppUpdater.githubError(403, "10", null, null, "Forbidden"))
        assertEquals("GitHub 请求已达上限，请 2 分钟后再试",
            AppUpdater.githubError(403, "0", "1061", null, "", 1000))
        assertEquals("GitHub 请求已达上限，请 1 分钟后再试",
            AppUpdater.githubError(429, null, null, "30", ""))
        assertEquals("GitHub 请求已达上限，请稍后再试",
            AppUpdater.githubError(403, null, null, null, "secondary rate limit"))
    }

    @Test
    fun manifestIgnoresLegacyRolloutField() {
        // 旧清单仍带 rollout: 0；新客户端不再解析这个字段，不能因此拒绝清单。
        val manifest = AppUpdater.parseManifest(
            validManifestJson().replace("\"publishedAt\"", "\"rollout\": 0,\n          \"publishedAt\"")
        )
        assertNotNull(manifest)
        assertEquals("5.2.2", manifest!!.versionName)
    }

    @Test
    fun manifestRejectsBadShaAndHttpUrl() {
        val valid = validManifestJson()
        assertNotNull(AppUpdater.parseManifest(valid))
        assertNull(AppUpdater.parseManifest(valid.replace("a".repeat(64), "short")))
        assertNull(
            AppUpdater.parseManifest(
                valid.replace("https://dzhz.zyxf.top", "http://dzhz.zyxf.top")
            )
        )
    }

    @Test
    fun newestManifestPrefersStableOverSameBasePreviewEvenIfPublishedEarlier() {
        val stable = UpdateManifest(
            schema = 1,
            channel = "stable",
            versionName = "6.3.0",
            apkUrl = "https://example.com/app.apk",
            sha256 = "a".repeat(64),
            publishedAt = "2026-11-30T12:27:30Z",
        )
        val preview = stable.copy(
            channel = "preview",
            versionName = "6.3.0-beta.4",
            publishedAt = "2026-11-30T12:28:43Z",
        )
        val nextPreview = stable.copy(
            channel = "preview",
            versionName = "6.3.1-beta.1",
            publishedAt = "2026-12-01T08:00:00Z",
        )

        assertEquals("6.3.0", AppUpdater.pickNewestManifest(stable, preview)!!.versionName)
        assertEquals("6.3.0", AppUpdater.pickNewestManifest(preview, stable)!!.versionName)
        assertEquals("6.3.1-beta.1", AppUpdater.pickNewestManifest(stable, nextPreview)!!.versionName)
        assertEquals("6.3.0", AppUpdater.pickNewestManifest(stable, null)!!.versionName)

        // versionCode 不同就按它（#1021）：版本名回调后，code 更大的那份才是新的
        val rolledBack = stable.copy(versionName = "6.2.9", versionCode = 110)
        assertEquals("6.2.9", AppUpdater.pickNewestManifest(stable.copy(versionCode = 109), rolledBack)!!.versionName)
        // 同码回退到版本名
        assertEquals("6.3.0", AppUpdater.pickNewestManifest(stable.copy(versionCode = 109), preview.copy(versionCode = 109))!!.versionName)
    }

    @Test
    fun channelLabelAndNormalization() {
        assertEquals("Cloudflare", AppUpdater.channelLabel(AppUpdater.CHANNEL_CLOUDFLARE))
        assertEquals("GitHub", AppUpdater.channelLabel(AppUpdater.CHANNEL_GITHUB))
        for (value in listOf(null, "", "aliyun", "oss", "stable", "gitee", "r2", "Cloudflare")) {
            assertEquals(AppUpdater.CHANNEL_CLOUDFLARE, AppUpdater.normalizeChannel(value))
        }
        assertEquals(AppUpdater.CHANNEL_GITHUB, AppUpdater.normalizeChannel("github_latest"))
        assertEquals(AppUpdater.channelKeys.size, AppUpdater.channelLabels.size)
    }
}
