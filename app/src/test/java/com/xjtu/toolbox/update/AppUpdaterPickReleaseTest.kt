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
    fun pickRelease_betaTrackSkipsDev_devTrackIncludesDev() {
        val releases = buildJsonArray {
            add(buildReleaseJson(tagName = "v6.3.0", name = "v6.3.0", prerelease = false))
            add(buildReleaseJson(tagName = "v6.3.1-dev.3", name = "6.3.1-dev.3", prerelease = true))
        }

        // stable 只看正式版
        val stablePick = AppUpdater.pickRelease(releases, "6.3.0", UpdateTrack.STABLE)
        assertEquals("6.3.0", stablePick!!.version)

        // beta 不接收 dev，回落到 6.3.0
        val betaPick = AppUpdater.pickRelease(releases, "6.3.0", UpdateTrack.BETA)
        assertEquals("6.3.0", betaPick!!.version)

        // dev 能收到 6.3.1-dev.3
        val devPick = AppUpdater.pickRelease(releases, "6.3.0", UpdateTrack.DEV)
        assertEquals("6.3.1-dev.3", devPick!!.version)
        assertTrue(devPick.isPreview)

        // 同基号下 beta 不进 dev 轨道：beta 是 dev 某次提交切出来的快照，比同核心最新的 dev 旧。
        // 以前这里断言「dev 平滑升到 beta」——那正是 #725 里 beta/dev 横跳的根源，现已改成只收 dev。
        val mixed = buildJsonArray {
            add(buildReleaseJson(tagName = "v6.3.1-dev.5", name = "6.3.1-dev.5", prerelease = true))
            add(buildReleaseJson(tagName = "v6.3.1-beta.1", name = "6.3.1-beta.1", prerelease = true))
        }
        val devPickMixed = AppUpdater.pickRelease(mixed, "6.3.1-dev.4", UpdateTrack.DEV)
        assertEquals("6.3.1-dev.5", devPickMixed!!.version)
        // beta 轨道照旧只收 beta，dev 依旧被跳过
        val betaPickMixed = AppUpdater.pickRelease(mixed, "6.3.1-beta.1", UpdateTrack.BETA)
        assertEquals("6.3.1-beta.1", betaPickMixed!!.version)
    }

    @Test
    fun devTrackTreatsNewerDevAsUpdateOverInstalledBeta() {
        fun info(version: String, isPreview: Boolean = true) = AppUpdateInfo(
            version = version,
            notes = "",
            downloadUrl = "https://example.com/$version.apk",
            releaseUrl = "https://example.com/$version",
            isPreview = isPreview,
        )

        // 装 beta.2、切到 dev 轨道：同核心的 dev 不落后于 beta（beta 是 dev 的快照），应当提示更新
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-beta.2", info("6.3.1-dev.9"), UpdateTrack.DEV))
        // 反向：本机已是更新的 dev 时，同核心的 beta 不能把用户拉回去
        assertFalse(AppUpdater.isNewerUpdate("6.3.1-dev.9", info("6.3.1-beta.2"), UpdateTrack.DEV))
        // 跨核心仍按核心号：核心更高的 beta 比本机的 dev 新
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.9", info("6.3.2-beta.1"), UpdateTrack.DEV))
        // 同核心的正式版仍高于任何预发布（晋升正常）
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.9", info("6.3.1", isPreview = false), UpdateTrack.DEV))
        // dev 之间照常按序号比
        assertTrue(AppUpdater.isNewerUpdate("6.3.1-dev.9", info("6.3.1-dev.10"), UpdateTrack.DEV))
        assertFalse(AppUpdater.isNewerUpdate("6.3.1-dev.10", info("6.3.1-dev.9"), UpdateTrack.DEV))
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
