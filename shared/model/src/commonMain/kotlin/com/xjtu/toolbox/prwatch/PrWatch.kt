package com.xjtu.toolbox.prwatch

import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.GithubHttpResponse
import com.xjtu.toolbox.community.githubApiExceptionOf
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/*
 * 在 App 里看本仓库的 PR、它的 CI 和安装包（#1092、#1128）。
 *
 * 安装包就是 PR Gate 传到 Actions 的那份产物，不另存一处。包自己写着的编号不能当真
 * （测试签名是公开的，PR 也能改自己的打包流程），来源一律以 GitHub 上的运行记录为准，见 [GithubPrSource.latestBuild]。
 */

enum class PrState { OPEN, MERGED, CLOSED }

data class PullRequest(
    val number: Int,
    val title: String,
    val author: String,
    val state: PrState,
    val draft: Boolean,
    /** 来源分支最新的提交。 */
    val headSha: String,
    val headBranch: String,
    /** 来源仓库（`owner/name`）；fork 被删掉后为空。 */
    val headRepo: String,
    val headRepoId: Long = 0,
) {
    val pageUrl: String get() = pageUrl(number)

    companion object {
        fun pageUrl(number: Int): String = "https://github.com/${CommunityRepo.OWNER}/${CommunityRepo.NAME}/pull/$number"
    }
}

enum class CheckState { FAILED, RUNNING, PASSED, SKIPPED }

data class CheckItem(val name: String, val state: CheckState, val url: String)

/** 一个 PR 的检查合起来看：有红算红，有没跑完的算在跑。空表为 null。 */
fun List<CheckItem>.overall(): CheckState? = minOfOrNull { it.state }

/** 「1 项没过 · 2 项在跑 · 8 项通过」；跳过的不提。 */
fun List<CheckItem>.summary(): String = listOfNotNull(
    count { it.state == CheckState.FAILED }.takeIf { it > 0 }?.let { "$it 项没过" },
    count { it.state == CheckState.RUNNING }.takeIf { it > 0 }?.let { "$it 项在跑" },
    count { it.state == CheckState.PASSED }.takeIf { it > 0 }?.let { "$it 项通过" },
).joinToString(" · ").ifEmpty { "没有检查" }

/** 某个 PR 的一次安装包。 */
data class PrPackage(
    val prNumber: Int,
    val artifactId: Long,
    val runId: Long,
    /** PR Gate 的运行序号，越大越新。 */
    val runNumber: Int,
    val headSha: String,
    val sizeBytes: Long,
    /** 产物的 SHA-256，小写十六进制。 */
    val sha256: String,
    /** ISO 8601。 */
    val createdAt: String,
    /** Actions 的产物只留几天，过期后要重跑 CI。 */
    val expired: Boolean,
) {
    /** 接口下载地址，要登录。 */
    val downloadUrl: String
        get() = "https://api.github.com/repos/${CommunityRepo.OWNER}/${CommunityRepo.NAME}/actions/artifacts/$artifactId/zip"

    /** 浏览器下载地址，浏览器里要登录过 GitHub。 */
    val browserUrl: String
        get() = "https://github.com/${CommunityRepo.OWNER}/${CommunityRepo.NAME}/actions/runs/$runId/artifacts/$artifactId"

    fun isInstalledAs(installed: InstalledPr?): Boolean =
        installed != null && installed.number == prNumber && headSha.startsWith(installed.sha)

    /**
     * 是否该替换已装的那个包。换了 PR 就算；同一个 PR 要提交不同且运行序号更大——
     * 强制推送回旧提交也算新的，同一提交重跑不算，手动装了更新的包也不会被引回旧的。
     */
    fun replaces(installed: InstalledPr?): Boolean = installed == null || installed.number != prNumber ||
        (!headSha.startsWith(installed.sha) && runNumber > installed.runNumber)
}

/** 装着的 PR 包。[sha] 是提交号，可以只有前几位。 */
data class InstalledPr(val number: Int, val sha: String, val runNumber: Int) {
    val versionSuffix: String get() = "pr.$number.$runNumber.${sha.take(SHORT_SHA)}"

    companion object {
        const val SHORT_SHA = 7
        private val VERSION = Regex("""-pr\.(\d+)\.(\d+)\.([0-9a-f]{7,40})$""")

        /** 从版本名里认：`6.7.0-pr.1134.5678.1a2b3c4`。 */
        fun fromVersionName(name: String?): InstalledPr? = VERSION.find(name.orEmpty())?.destructured?.let { (pr, run, sha) ->
            InstalledPr(pr.toIntOrNull() ?: return null, sha, run.toIntOrNull() ?: return null)
        }
    }
}

interface PrSource {
    suspend fun openPulls(): List<PullRequest>
    suspend fun pull(number: Int): PullRequest

    /** 某个提交的各项检查，没过的在前。 */
    suspend fun checks(sha: String): List<CheckItem>

    /** 这个 PR 最新的安装包；还没出过包（草稿没贴标签、还在编）返回 null。 */
    suspend fun latestBuild(pull: PullRequest): PrPackage?
}

/** [get] 读 GitHub REST，路径从 `/repos/…` 写起，见 `GithubAccount.get`。 */
class GithubPrSource(private val get: suspend (path: String) -> GithubHttpResponse) : PrSource {
    private val repo = "/repos/${CommunityRepo.OWNER}/${CommunityRepo.NAME}"

    override suspend fun openPulls(): List<PullRequest> =
        read("$repo/pulls?state=open&sort=updated&direction=desc&per_page=100").jsonArray.map { pullOf(it.jsonObject) }

    override suspend fun pull(number: Int): PullRequest = pullOf(read("$repo/pulls/$number").jsonObject)

    override suspend fun checks(sha: String): List<CheckItem> {
        require(sha.matches(SHA)) { "提交号不对" }
        return read("$repo/commits/$sha/check-runs?per_page=100").jsonObject.list("check_runs")
            .map { checkOf(it.jsonObject) }
            .sortedWith(compareBy({ it.state }, { it.name }))
    }

    override suspend fun latestBuild(pull: PullRequest): PrPackage? {
        val artifacts = read("$repo/actions/artifacts?name=${artifactName(pull.number)}&per_page=100").jsonObject
            .list("artifacts").map { it.jsonObject }
            // 名字谁都能起，别的 PR 也能传一堆同名的：先按产物自带的来源筛掉，再回头查那次运行核对
            .mapNotNull { artifact ->
                val origin = artifact["workflow_run"] as? JsonObject ?: return@mapNotNull null
                if (origin.long("head_repository_id") != pull.headRepoId || origin.text("head_branch") != pull.headBranch) return@mapNotNull null
                origin.long("id")?.let { it to artifact }
            }
            // 按运行先后，不按上传时间：旧的那次重跑会更晚传上来
            .sortedByDescending { (runId, _) -> runId }
        for ((runId, artifact) in artifacts.take(3)) {
            val run = read("$repo/actions/runs/$runId").jsonObject
            if (belongsTo(run, pull)) packageOf(artifact, run, pull.number)?.let { return it }
        }
        return null
    }

    /** 这次运行确实是本仓库的 PR Gate，并且来自这个 PR 的分支。 */
    private fun belongsTo(run: JsonObject, pull: PullRequest): Boolean =
        run.text("path").substringBefore('@') == GATE_WORKFLOW &&
            run.text("event") == "pull_request" &&
            pull.headRepo.isNotEmpty() &&
            (run["head_repository"] as? JsonObject)?.text("full_name") == pull.headRepo &&
            run.text("head_branch") == pull.headBranch

    private fun packageOf(artifact: JsonObject, run: JsonObject, number: Int): PrPackage? {
        val sha = run.text("head_sha")
        val digest = artifact.text("digest").removePrefix("sha256:").lowercase()
        if (!sha.matches(SHA) || !digest.matches(SHA256)) return null
        return PrPackage(
            prNumber = number,
            artifactId = artifact.long("id") ?: return null,
            runId = run.long("id") ?: return null,
            runNumber = run.int("run_number") ?: return null,
            headSha = sha,
            sizeBytes = artifact.long("size_in_bytes") ?: 0,
            sha256 = digest,
            createdAt = artifact.text("created_at"),
            expired = artifact.bool("expired"),
        )
    }

    private suspend fun read(path: String): JsonElement {
        val response = get(path)
        if (response.status !in 200..299) throw githubApiExceptionOf(response)
        return AppJson.parseToJsonElement(response.body)
    }

    companion object {
        const val GATE_WORKFLOW = ".github/workflows/pr-gate.yml"
        private val SHA = Regex("[0-9a-f]{40}")
        private val SHA256 = Regex("[0-9a-f]{64}")

        /** 与 `pr-gate.yml` 里上传的文件名一致。 */
        fun artifactName(number: Int): String = "dzhz-pr-$number.apk"

        private fun pullOf(o: JsonObject): PullRequest {
            val head = o["head"] as? JsonObject ?: JsonObject(emptyMap())
            return PullRequest(
                number = o.int("number") ?: error("PR 信息不完整"),
                title = o.text("title"),
                author = (o["user"] as? JsonObject)?.text("login").orEmpty(),
                state = when {
                    o.text("state") == "open" -> PrState.OPEN
                    o.text("merged_at").isNotEmpty() -> PrState.MERGED
                    else -> PrState.CLOSED
                },
                draft = o.bool("draft"),
                headSha = head.text("sha"),
                headBranch = head.text("ref"),
                headRepo = (head["repo"] as? JsonObject)?.text("full_name").orEmpty(),
                headRepoId = (head["repo"] as? JsonObject)?.long("id") ?: 0,
            )
        }

        private fun checkOf(o: JsonObject) = CheckItem(
            name = o.text("name"),
            state = if (o.text("status") != "completed") CheckState.RUNNING else when (o.text("conclusion")) {
                "success" -> CheckState.PASSED
                "skipped", "neutral" -> CheckState.SKIPPED
                else -> CheckState.FAILED
            },
            url = o.text("html_url"),
        )

        private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
        private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
        private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true
        private fun JsonObject.list(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
    }
}

/** 正在追踪哪个 PR；0 = 没有。 */
class PrWatchStore(private val store: KeyValueStore = keyValueStore("pr_watch")) {
    var tracked: Int
        get() = store.getString("tracked")?.toIntOrNull() ?: 0
        set(value) = if (value > 0) store.putString("tracked", value.toString()) else store.remove("tracked")
}
