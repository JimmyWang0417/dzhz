package com.xjtu.toolbox.update

import com.xjtu.toolbox.main.shouldAutoCheckUpdate
import com.xjtu.toolbox.prwatch.PrPackage
import com.xjtu.toolbox.prwatch.PrState
import com.xjtu.toolbox.prwatch.PullRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrBuildTest {
    private val sha = "1a2b3c4" + "0".repeat(33)

    @Test
    fun updateInfoPointsAtTheArtifactAndCarriesItsDigest() {
        val pull = PullRequest(1134, "标题", "someone", PrState.OPEN, false, sha, "feat/x", "xjtu-dzhz/dzhz")
        val build = PrPackage(1134, 7, 9, 50, sha, 65_000_000, "c".repeat(64), "2026-12-24T08:00:00Z", expired = false)
        val info = PrBuild.toUpdateInfo(pull, build)
        assertEquals("PR #1134-1a2b3c4", info.version)
        assertEquals(1134, info.prNumber)
        assertEquals("https://api.github.com/repos/xjtu-dzhz/dzhz/actions/artifacts/7/zip", info.downloadUrl)
        assertEquals("https://github.com/xjtu-dzhz/dzhz/actions/runs/9/artifacts/7", info.releaseUrl)
        assertEquals("c".repeat(64), info.sha256)
        assertTrue(info.publishedAtMillis > 0)
    }

    @Test
    fun prBuildIgnoresDailyLimit() {
        val now = 10 * AppUpdater.AUTO_CHECK_INTERVAL_MS
        assertTrue(shouldAutoCheckUpdate(isPrBuild = true, lastCheckAt = now - 1, now = now))
        assertFalse(shouldAutoCheckUpdate(isPrBuild = false, lastCheckAt = now - 1, now = now))
        assertTrue(shouldAutoCheckUpdate(isPrBuild = false, lastCheckAt = 0, now = now))
    }
}
