package com.xjtu.toolbox.prwatch

import com.xjtu.toolbox.community.GithubApiException
import com.xjtu.toolbox.community.GithubHttpResponse
import com.xjtu.toolbox.community.GithubRestTransport
import com.xjtu.toolbox.community.getAs
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrWatchTest {
    private val sha = "1a2b3c4" + "0".repeat(33)
    private val digest = "c".repeat(64)
    private val pull = PullRequest(1134, "标题", "someone", PrState.OPEN, false, sha, "feat/x", "xjtu-dzhz/dzhz", 1)

    private fun artifact(id: Int, run: Int, at: String, expired: Boolean = false, repoId: Int = 1) =
        """{"id":$id,"size_in_bytes":65000000,"digest":"sha256:$digest","expired":$expired,"created_at":"$at","workflow_run":{"id":$run,"head_repository_id":$repoId,"head_branch":"feat/x"}}"""

    private fun run(id: Int, branch: String = "feat/x", repo: String = "xjtu-dzhz/dzhz", path: String = ".github/workflows/pr-gate.yml", event: String = "pull_request") =
        """{"id":$id,"run_number":${id * 10},"path":"$path","event":"$event","head_branch":"$branch","head_sha":"$sha","head_repository":{"full_name":"$repo"}}"""

    private fun source(vararg replies: Pair<String, String>) = GithubPrSource { path ->
        val body = replies.firstOrNull { path.startsWith("/repos/xjtu-dzhz/dzhz" + it.first) }?.second
        GithubHttpResponse(if (body == null) 404 else 200, body.orEmpty())
    }

    @Test
    fun latestPackageComesFromThisPullsOwnGateRun() = runTest {
        val build = source(
            "/actions/artifacts?name=dzhz-pr-1134.apk" to
                """{"artifacts":[${artifact(1, 1, "2026-12-24T01:00:00Z")},${artifact(2, 2, "2026-12-24T03:00:00Z")}]}""",
            "/actions/runs/1" to run(1), "/actions/runs/2" to run(2),
        ).latestBuild(pull)!!
        assertEquals(2L, build.artifactId)
        assertEquals(20, build.runNumber)
        assertEquals(digest, build.sha256)
        assertEquals("https://github.com/xjtu-dzhz/dzhz/actions/runs/2/artifacts/2", build.browserUrl)
    }

    @Test
    fun packagesFromOtherBranchesReposOrWorkflowsAreIgnored() = runTest {
        val fakes = listOf(
            run(1, branch = "feat/other"), run(1, repo = "someone/dzhz"),
            run(1, path = ".github/workflows/evil.yml"), run(1, event = "push"),
        )
        for (fake in fakes) assertNull(
            source("/actions/artifacts" to """{"artifacts":[${artifact(1, 1, "2026-12-24T01:00:00Z")}]}""", "/actions/runs/1" to fake)
                .latestBuild(pull),
            fake,
        )
        // 别的 fork 传再多同名的也挡不住真的
        val flood = (10..20).joinToString(",") { artifact(it, it, "2026-12-24T09:00:00Z", repoId = 2) }
        assertEquals(1L, source(
            "/actions/artifacts" to """{"artifacts":[$flood,${artifact(1, 1, "2026-12-24T01:00:00Z")}]}""", "/actions/runs/1" to run(1),
        ).latestBuild(pull)?.artifactId)
        // 冒名的更新一些，也要往下找到真的那个
        val build = source(
            "/actions/artifacts" to """{"artifacts":[${artifact(9, 9, "2026-12-24T09:00:00Z")},${artifact(1, 1, "2026-12-24T01:00:00Z")}]}""",
            "/actions/runs/9" to run(9, repo = "someone/dzhz"), "/actions/runs/1" to run(1),
        ).latestBuild(pull)
        assertEquals(1L, build?.artifactId)
    }

    @Test
    fun checksPutFailuresFirstAndSummarize() = runTest {
        fun check(name: String, status: String, conclusion: String?) =
            """{"name":"$name","status":"$status","conclusion":${conclusion?.let { "\"$it\"" }},"html_url":"https://x"}"""
        val checks = source(
            "/commits/$sha/check-runs" to "{\"check_runs\":[" + listOf(
                check("app", "completed", "success"), check("ios", "completed", "skipped"),
                check("jvm", "in_progress", null), check("wasm", "completed", "timed_out"),
            ).joinToString(",") + "]}",
        ).checks(sha)
        assertEquals(listOf("wasm", "jvm", "app", "ios"), checks.map { it.name })
        assertEquals(CheckState.FAILED, checks.overall())
        assertEquals("1 项没过 · 1 项在跑 · 1 项通过", checks.summary())
        assertNull(emptyList<CheckItem>().overall())
    }

    @Test
    fun onlyANewerBuildOfAnotherCommitReplacesTheInstalledOne() {
        fun pkg(head: String, run: Int, pr: Int = 1134) = PrPackage(pr, 1, 1, run, head, 1, digest, "", false)
        val installed = InstalledPr(1134, sha.take(7), 50)
        val other = "b".repeat(40)
        assertTrue(pkg(sha, 50).isInstalledAs(installed))
        assertFalse(pkg(other, 49).isInstalledAs(installed))
        assertFalse(pkg(sha, 50, pr = 1).isInstalledAs(installed))
        assertTrue(pkg(other, 51).replaces(installed))
        assertFalse(pkg(other, 49).replaces(installed))
        assertFalse(pkg(sha, 51).replaces(installed))
        // 换了 PR，序号再小也要换
        assertTrue(pkg(other, 1, pr = 1199).replaces(installed))
        assertTrue(pkg(sha, 1).replaces(null))
    }

    @Test
    fun installedPrIsReadBackFromTheVersionName() {
        val installed = InstalledPr(1134, sha, 5678)
        assertEquals(InstalledPr(1134, "1a2b3c4", 5678), InstalledPr.fromVersionName("6.7.0-" + installed.versionSuffix))
        for (name in listOf(null, "", "6.7.0", "6.7.0-dev.8", "6.7.0-pr.1134")) assertNull(InstalledPr.fromVersionName(name))
    }

    @Test
    fun requestFallsBackToAnonymousWhenTheLoginIsRejected() = runTest {
        suspend fun statuses(first: GithubHttpResponse): Triple<Int, Int, Int> {
            var calls = 0
            var signedOut = 0
            val transport = GithubRestTransport { _, headers ->
                calls++
                if ("Authorization" in headers) first else GithubHttpResponse(200, "{}")
            }
            return Triple(transport.getAs("t", "/rate_limit") { signedOut++ }.status, calls, signedOut)
        }
        assertEquals(Triple(200, 2, 1), statuses(GithubHttpResponse(401, "")))
        assertEquals(Triple(200, 2, 0), statuses(GithubHttpResponse(403, "")))
        assertEquals(Triple(403, 1, 0), statuses(GithubHttpResponse(403, "", rateLimitRemaining = "0")))
        assertEquals(Triple(200, 1, 0), statuses(GithubHttpResponse(200, "{}")))
    }

    @Test
    fun failedRequestsSurface() = runTest {
        assertEquals(404, assertFailsWith<GithubApiException> { source().pull(1) }.statusCode)
    }
}
