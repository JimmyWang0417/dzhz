package com.xjtu.toolbox.update

import com.xjtu.toolbox.community.authorize
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.isPrimitive
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import com.xjtu.toolbox.network.HttpClients
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.bulletin.BulletinRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 更新版本轨道：正式版 / 测试版 / 开发版。
 *
 * 开发版是独立应用「岱宗盒子 Dev」（包名 [AppUpdater.DEV_APP_PACKAGE]，#926）：主应用只在
 * [STABLE] / [BETA] 之间选，Dev 应用固定 [DEV]，两边不互相切换——换轨道等于装另一个应用。
 */
enum class UpdateTrack(
    val key: String,
    val label: String,
    val description: String,
) {
    STABLE("stable", "正式版 (Stable)", "经过完整测试的稳定版本，推荐日常使用"), // l10n-ignore
    BETA("beta", "测试版 (Beta)", "每 2 天定时同步的测试版本，尝鲜新功能，相对稳定"), // l10n-ignore
    DEV("dev", "开发版 (Dev)", "独立应用「岱宗盒子 Dev」，每次提交自动构建的调试包，仅托管在 GitHub（体积较大、可能卡顿或不稳定）"), // l10n-ignore
    ;

    val includesBeta: Boolean get() = this == BETA || this == DEV

    /**
     * 是否读 Cloudflare 上的 `preview.json`。
     * 那份清单装的是 beta（主应用的包）；Dev 应用单独读 dev.json，见 [AppUpdater.fetchLatest]。
     */
    val readsPreviewManifest: Boolean get() = this == BETA

    companion object {
        fun fromKey(raw: String?): UpdateTrack = when (raw?.trim()?.lowercase()) {
            "beta", "preview" -> BETA
            "dev", "alpha" -> DEV
            else -> STABLE
        }

        fun defaultForVersion(versionName: String, isPreviewBuild: Boolean): UpdateTrack {
            val lower = versionName.trim().lowercase()
            return when {
                "-dev." in lower || lower.endsWith("-dev") -> DEV
                "-beta." in lower || isPreviewBuild -> BETA
                else -> STABLE
            }
        }

        /** 本安装包能选的轨道：Dev 应用只有 [DEV]，主应用只有 [STABLE] / [BETA]。 */
        fun selectable(isDevApp: Boolean): List<UpdateTrack> =
            if (isDevApp) listOf(DEV) else listOf(STABLE, BETA)

        /**
         * 把存下（或按版本号推断）的轨道落到本安装包能用的那条。
         * 主应用里的 [DEV] 来自同包名的旧开发版：开发版搬去独立应用后，这些人自动回到 [BETA]。
         */
        fun effective(track: UpdateTrack, isDevApp: Boolean): UpdateTrack = when {
            isDevApp -> DEV
            track == DEV -> BETA
            else -> track
        }
    }
}

@Serializable
data class AppUpdateInfo(
    val version: String,
    val notes: String,
    val downloadUrl: String,
    val releaseUrl: String,
    val channel: String = AppUpdater.CHANNEL_CLOUDFLARE,
    val channelLabel: String = AppUpdater.channelLabel(channel),
    val isPreview: Boolean = false,
    val sha256: String? = null,  // 小写十六进制，不带前缀
    val publishedAtMillis: Long = 0,
    val versionCode: Int = 0,
    /** 清单里的备用下载地址，主地址失败时依次尝试。 */
    val mirrors: List<String> = emptyList(),
    /**
     * 来自哪个 PR 的测试包；0 = 不是。测试包是 GitHub Actions 的产物：[downloadUrl] 要带 GitHub 登录，
     * 没登录时去浏览器打开 [releaseUrl]。
     */
    val prNumber: Int = 0,
) {
    /** 能拿来核对安装包的 SHA-256；没给或写法不对为 null，这种包不下。 */
    val verifiedSha256: String?
        get() = sha256?.trim()?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }

    /** 是不是同一个包：线路不同、内容相同也算。 */
    fun samePackage(other: AppUpdateInfo): Boolean =
        version == other.version && verifiedSha256 == other.verifiedSha256
}

/** Cloudflare R2 上的 stable.json / preview.json / dev.json 结构。 */
@Serializable
data class UpdateManifest(
    val schema: Int = 0,
    val channel: String = "",
    val versionName: String = "",
    val versionCode: Int = 0,
    val apkUrl: String = "",
    val mirrors: List<String> = emptyList(),
    val sha256: String = "",
    val size: Long = 0,
    val notes: String = "",
    val releaseUrl: String = "",
    val publishedAt: String = "",
)

object AppUpdater {
    const val CHANNEL_CLOUDFLARE = "cloudflare"
    const val CHANNEL_GITHUB = "github"
    const val R2_BASE_URL = "https://dl.dzhz.top"
    const val AUTO_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

    /** 独立的开发版应用「岱宗盒子 Dev」（#926），与主应用并存，数据和登录各自独立。 */
    const val DEV_APP_PACKAGE = "com.xjtu.toolbox.dev"

    /**
     * Dev 应用在 GitHub 上的 pre-release 名前缀（`Dev-6.6.6-dev.12`，tag 仍是 `v6.6.6-dev.12`）。
     * 带前缀是为了让装着旧版的人看不见它：旧客户端把 name 当版本号，`Dev-…` 的核心号解析成 0，
     * 永远不算更新，同包名的旧开发版因此只会收到过渡版，不会被一个装上去是另一个应用的包反复提示；
     * 名字里又带着 `-dev.`，旧测试版照旧把它当 dev 跳过。
     */
    const val DEV_APP_RELEASE_PREFIX = "Dev-"

    /** 发版 workflow 写进 GitHub Release 正文的内部版本号标记（#1021）：`<!-- versionCode: 109 -->`。 */
    private val VERSION_CODE_MARKER = Regex("""<!--\s*versionCode\s*:\s*(\d+)\s*-->""", RegexOption.IGNORE_CASE)

    /** 从 Release 正文取 versionCode；没有标记（历史 Release）返回 0，比较时回退到版本名。 */
    internal fun parseVersionCode(body: String): Int =
        VERSION_CODE_MARKER.find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /**
     * 挑候选时两个版本谁新（#1021），按 (有无 versionCode, versionCode, 语义版本号, 发布时刻) 逐级比，是全序：
     * - 带 versionCode 的一律排在没带的前面。没带的只有本功能上线前的历史 Release，不会比带码的新；
     *   要是按版本名和带码的比，版本名回调过的修复包会被一个旧的历史 Release 压掉，而且结果随候选顺序变。
     * - 都带码时只看 versionCode（安装器也只认它），显示版本号因此可以回调；同码再按语义版本号、发布时刻。
     * - 都没带时照旧按语义版本号、发布时刻。
     *
     * 判断「比本机新」用的是 [isNewerUpdate]，不走这里。
     */
    internal fun compareRelease(
        codeA: Int, nameA: String, publishedA: Long,
        codeB: Int, nameB: String, publishedB: Long,
    ): Int {
        val hasA = codeA > 0
        val hasB = codeB > 0
        if (hasA != hasB) return if (hasA) 1 else -1
        if (hasA && codeA != codeB) return codeA.compareTo(codeB)
        val cmp = BulletinRules.compareVersions(nameA, nameB)
        return if (cmp != 0) cmp else publishedA.compareTo(publishedB)
    }

    private fun compareInfo(a: AppUpdateInfo, b: AppUpdateInfo): Int = compareRelease(
        a.versionCode, a.version, a.publishedAtMillis,
        b.versionCode, b.version, b.publishedAtMillis,
    )

    val channelKeys = listOf(
        CHANNEL_CLOUDFLARE,
        CHANNEL_GITHUB,
    )

    val channelLabels = listOf(
        "Cloudflare",
        "GitHub",
    )

    private val client = HttpClients.base.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** 清单很小，不能像 APK 下载一样等 120 秒；R2 不可用时尽快回退。 */
    private val manifestClient = HttpClients.base.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")


    fun normalizeChannel(channel: String?): String = when (channel?.trim()?.lowercase()) {
        CHANNEL_GITHUB, "github_latest" -> CHANNEL_GITHUB
        // 旧版本的 stable/beta、已下线的 Gitee 和阿里云都走默认渠道。
        else -> CHANNEL_CLOUDFLARE
    }

    fun channelLabel(channel: String?): String = channelLabels[channelKeys.indexOf(normalizeChannel(channel))]

    /** 清单自带 releaseUrl；拿不到时用 GitHub 发布页兜底。 */
    fun releasesPageUrl(): String = "https://github.com/xjtu-dzhz/dzhz/releases/latest"

    /**
     * 拉当前渠道的最新 Release，不跟本机版本比。
     * 强制更新点「立即更新」必须走这条：公告已经认定要升，再过滤一次会误报「暂未查到」。
     */
    suspend fun fetchLatest(
        channel: String,
        track: UpdateTrack = UpdateTrack.STABLE,
    ): AppUpdateInfo = withContext(Dispatchers.IO) {
        when {
            // Dev 检查更新和主应用的「安装开发版」共用独立清单，APK 始终从 GitHub 下载。
            track == UpdateTrack.DEV -> latestDev(fetchManifest("$R2_BASE_URL/dev.json")) {
                fetchGithubLatest(UpdateTrack.DEV)
            }
            normalizeChannel(channel) == CHANNEL_GITHUB -> fetchGithubLatest(track)
            else -> fetchCloudflareLatest(track.readsPreviewManifest)
                ?: fetchFallbackLatest(track)
                ?: error(AppStrings.current.updateCheckFailed)
        }
    }

    private val devRefreshAfterMs = TimeUnit.HOURS.toMillis(6)

    /** 只接受独立应用的版本和对应资产。R2 不可用时保留 GitHub 的具体报错。 */
    internal suspend fun latestDev(
        manifest: UpdateManifest?,
        nowMillis: Long = System.currentTimeMillis(),
        github: suspend () -> AppUpdateInfo,
    ): AppUpdateInfo {
        val version = manifest?.versionName ?: return github()
        val releases = "https://github.com/xjtu-dzhz/dzhz/releases"
        if (manifest.channel != "dev" || !Regex("""\d+\.\d+\.\d+-dev\.\d+""").matches(version) ||
            manifest.versionCode <= 0 || manifest.releaseUrl != "$releases/tag/v$version" ||
            manifest.apkUrl != "$releases/download/v$version/xjtu-toolbox-dev-$version.apk" ||
            manifest.mirrors.isNotEmpty()
        ) return github()
        val cached = manifest.toUpdateInfo(CHANNEL_GITHUB).copy(isPreview = true)
        // R2 写入失败时旧清单仍然有效。超过 6 小时或时间异常时向 GitHub 核对，限流时仍可用清单。
        if (cached.publishedAtMillis > 0 && nowMillis - cached.publishedAtMillis in 0L until devRefreshAfterMs) {
            return cached
        }
        val remote = try {
            github()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return cached
        }
        return if (remote.verifiedSha256 != null && compareInfo(remote, cached) >= 0) remote else cached
    }

    private suspend fun fetchFallbackLatest(track: UpdateTrack): AppUpdateInfo? =
        runCatching { fetchGithubLatest(track) }.getOrNull()

    /** 清单不可用或字段非法时返回 null，交给 GitHub 兜底。 */
    private fun fetchCloudflareLatest(includePreview: Boolean): AppUpdateInfo? {
        val stable = fetchManifest("$R2_BASE_URL/stable.json")
        val preview = if (includePreview) fetchManifest("$R2_BASE_URL/preview.json") else null
        return pickNewestManifest(stable, preview)?.toUpdateInfo(CHANNEL_CLOUDFLARE)
    }

    internal fun pickNewestManifest(a: UpdateManifest?, b: UpdateManifest?): UpdateManifest? =
        listOfNotNull(a, b).maxWithOrNull { x, y ->
            // versionCode 不同就按它（#1021）；同码时按语义版本号（同基号下正式版 6.3.0 > 预览版 6.3.0-beta.4），
            // 避免预览版晚于正式版发布时盖掉正式版；同版本再按发布时刻比较。
            compareRelease(
                x.versionCode, x.versionName, x.publishedAtMillis(),
                y.versionCode, y.versionName, y.publishedAtMillis(),
            )
        }

    private fun UpdateManifest.publishedAtMillis(): Long =
        runCatching { java.time.Instant.parse(publishedAt).toEpochMilli() }.getOrDefault(0)

    private fun UpdateManifest.toUpdateInfo(channel: String): AppUpdateInfo = AppUpdateInfo(
        version = versionName,
        notes = notes,
        downloadUrl = apkUrl,
        releaseUrl = releaseUrl,
        channel = channel,
        channelLabel = channelLabel(channel),
        isPreview = this.channel == "preview",
        sha256 = sha256,
        publishedAtMillis = publishedAtMillis(),
        versionCode = versionCode,
        mirrors = mirrors.filter { it.startsWith("https://") }.distinct(),
    )

    private fun fetchManifest(url: String): UpdateManifest? {
        return try {
            val body = manifestClient.newCall(
                Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", "XJTUToolBox/${BuildConfig.VERSION_NAME}")
                    .build()
            ).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body?.string() ?: return null
            }
            parseManifest(body)
        } catch (_: Exception) {
            null
        }
    }

    /** 解析并校验清单；测试也直接用它。 */
    internal fun parseManifest(body: String): UpdateManifest? = runCatching {
        val manifest = AppJson.decodeFromString<UpdateManifest>(body)
        require(manifest.schema == 1) { "unsupported manifest schema" }
        require(manifest.versionName.isNotBlank()) { "versionName missing" }
        require(manifest.apkUrl.startsWith("https://")) { "apkUrl must be https" }
        require(manifest.sha256.matches(SHA256_REGEX)) { "sha256 invalid" }
        manifest
    }.getOrNull()

    private suspend fun fetchGithubLatest(
        track: UpdateTrack,
    ): AppUpdateInfo {
        if (track != UpdateTrack.STABLE) {
            val url = "https://api.github.com/repos/xjtu-dzhz/dzhz/releases?per_page=30"
            val array = AppJson.parseToJsonElement(fetchText(url)).jsonArray
            pickRelease(array, BuildConfig.VERSION_NAME, track)
                ?.let { return it }
            // 正式版是主应用的包，不能拿来给 Dev 应用兜底
            if (track == UpdateTrack.DEV) error(AppStrings.current.updateNoDevBuild)
        }
        return fetchGithubRelease()
    }

    private fun fetchText(url: String, accept: String = "application/json"): String =
        client.newCall(
            Request.Builder()
                .url(url)
                .header("Accept", accept)
                .header("User-Agent", "XJTUToolBox/${BuildConfig.VERSION_NAME}")
                .build()
        ).execute().use { response ->
            if (!response.isSuccessful) {
                error(githubError(
                    response.code,
                    response.header("X-RateLimit-Remaining"),
                    response.header("X-RateLimit-Reset"),
                    response.header("Retry-After"),
                    response.peekBody(2048).string(),
                ))
            }
            response.body?.string() ?: error(AppStrings.current.updateEmptyResponse)
        }

    internal fun githubError(
        code: Int, remaining: String?, reset: String?, retryAfter: String?, body: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
    ): String {
        val limited = code == 429 || (code == 403 &&
            (remaining == "0" || retryAfter != null || body.contains("rate limit", ignoreCase = true)))
        if (!limited) return AppStrings.current.updateServerStatus(code)
        val seconds = retryAfter?.toLongOrNull()?.takeIf { it > 0 }
            ?: reset?.toLongOrNull()?.takeIf { remaining == "0" && it > nowSeconds }?.minus(nowSeconds)
        val wait = if (seconds == null) AppStrings.current.updateWaitLater else AppStrings.current.updateWaitMinutes((seconds - 1) / 60 + 1)
        return AppStrings.current.updateGithubRateLimit(wait)
    }

    /** 仅当远端版本比本机新时返回，给设置里「检查更新」用。PR 测试包只看本 PR 的构建，不看两个参数。 */
    suspend fun check(
        channel: String,
        track: UpdateTrack = UpdateTrack.STABLE,
    ): AppUpdateInfo? {
        PrBuild.current?.let { return PrBuild.lookup(it.number, it).update }
        val latest = fetchLatest(channel, track)
        return latest.takeIf {
            isNewerUpdate(BuildConfig.VERSION_NAME, it, track)
        }
    }

    /**
     * 远端是否比本机新。
     *
     * 两边都有 versionCode 且不同时只看它（#1021）：安装器覆盖安装只认 versionCode，
     * versionName 给高了也能往回改，不会让客户端从此检测不到新包；versionCode 比本机低的包
     * 本来就装不上，也不该提示。同码（同一核心版本内连续的预发布）或远端没给（历史 Release）
     * 时回退到下面的版本名比较。
     */
    internal fun isNewerUpdate(
        current: String,
        candidate: AppUpdateInfo,
        track: UpdateTrack = UpdateTrack.STABLE,
        localCommitMillis: Long = BuildConfig.SOURCE_COMMIT_MILLIS,
        currentVersionCode: Int = BuildConfig.VERSION_CODE,
    ): Boolean {
        if (currentVersionCode > 0 && candidate.versionCode > 0 && currentVersionCode != candidate.versionCode) {
            return candidate.versionCode > currentVersionCode
        }
        if (track == UpdateTrack.DEV) {
            newerThanLocalBuild(current, candidate, localCommitMillis)?.let { return it }
        }
        return BulletinRules.compareVersions(current, candidate.version) < 0
    }

    /**
     * 本机是本地构建（`-dev.local`）、候选是同核心的预发布时：`local` 没有序号，按语义号比会排在
     * 所有数字序号之后，远端 dev 永远检测不到。改按时间比：候选发布晚于本机所在提交才算新；
     * 两边有一个时间不明就当候选更新（宁可多提示一次）。跨核心或候选是正式版时返回 null，照常比。
     */
    private fun newerThanLocalBuild(current: String, candidate: AppUpdateInfo, localCommitMillis: Long): Boolean? {
        val dash = current.indexOf('-')
        if (dash < 0 || !current.substring(dash + 1).equals("dev.local", ignoreCase = true)) return null
        val candidateDash = candidate.version.indexOf('-')
        if (candidateDash < 0 || candidate.version.substring(0, candidateDash) != current.substring(0, dash)) return null
        if (localCommitMillis <= 0 || candidate.publishedAtMillis <= 0) return true
        return candidate.publishedAtMillis > localCommitMillis
    }

    internal fun isDevPrerelease(version: String, tagName: String = ""): Boolean {
        val v = version.trim().lowercase()
        val t = tagName.trim().lowercase()
        return "-dev." in v || v.endsWith("-dev") || t.startsWith("dev-")
    }

    /** Dev 应用的 Release 名（`Dev-6.6.6-dev.12`）去掉前缀后的版本号；不是 Dev 应用的包返回 null。 */
    internal fun devAppVersion(name: String): String? =
        name.trim()
            .takeIf { it.startsWith(DEV_APP_RELEASE_PREFIX) }
            ?.removePrefix(DEV_APP_RELEASE_PREFIX)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /**
     * 预发布版在当前轨道里该不该进候选；该进就返回版本号（CI 约定 name 是完整版本号，
     * 如 6.3.1-beta.1；Dev 应用的是 Dev-6.3.1-dev.1），不该进返回 null。
     *
     * - BETA 只收 beta：主应用的旧开发版（`6.3.1-dev.N`，含过渡版）和 Dev 应用的包（`Dev-…`）都跳过；
     * - DEV（Dev 应用）只收带 [DEV_APP_RELEASE_PREFIX] 的包：同包名旧开发版和 beta 都是主应用的包，
     *   装上去是另一个应用。
     */
    private fun prereleaseVersionFor(
        track: UpdateTrack,
        name: String,
        tagName: String,
        hasApk: Boolean,
    ): String? {
        if (track == UpdateTrack.STABLE) return null
        // 预览版必须有 apk asset
        if (!hasApk) return null
        if (name.isBlank()) return null
        if (track == UpdateTrack.DEV) return devAppVersion(name)
        if (isDevPrerelease(name, tagName)) return null
        return name
    }

    fun pickRelease(
        releases: JsonArray,
        currentVersion: String,
        track: UpdateTrack,
    ): AppUpdateInfo? {
        val candidates = mutableListOf<AppUpdateInfo>()
        for (el in releases) {
            if (!el.isObject) continue
            val obj = el.jsonObject
            val draft = obj.get("draft")?.takeIf { it.isPrimitive }?.booleanValue ?: false
            if (draft) continue

            val isPrerelease = obj.get("prerelease")?.takeIf { it.isPrimitive }?.booleanValue ?: false
            val tagName = obj.get("tag_name")?.takeIf { it.isPrimitive }?.stringValue.orEmpty()
            val name = obj.get("name")?.takeIf { it.isPrimitive }?.stringValue?.trim().orEmpty()
            val body = obj.get("body")?.takeIf { it.isPrimitive }?.stringValue.orEmpty()
            val htmlUrl = obj.get("html_url")?.takeIf { it.isPrimitive }?.stringValue.orEmpty()

            val assets = obj.arr("assets")
            val apkAsset = assets
                ?.mapNotNull { item -> item.takeIf { it.isObject }?.jsonObject }
                ?.firstOrNull { asset ->
                    asset.get("name")?.stringValue?.endsWith(".apk", ignoreCase = true) == true
                }
            val downloadUrl = apkAsset?.get("browser_download_url")?.stringValue
            val sha256 = apkAsset
                ?.get("digest")
                ?.stringValue
                ?.removePrefix("sha256:")
                ?.trim()
                ?.lowercase()
                ?.takeIf { it.length == 64 }

            val version: String
            if (isPrerelease) {
                version = prereleaseVersionFor(
                    track = track,
                    name = name,
                    tagName = tagName,
                    hasApk = apkAsset != null && !downloadUrl.isNullOrBlank(),
                ) ?: continue
            } else {
                // 正式版是主应用的包，Dev 应用不收
                if (track == UpdateTrack.DEV) continue
                val ver = tagName.removePrefix("v").trim()
                if (ver.isBlank()) continue
                version = ver
            }

            val finalDownloadUrl = downloadUrl
                ?: "https://github.com/xjtu-dzhz/dzhz/releases/download/v$version/app-release.apk"

            candidates += AppUpdateInfo(
                version = version,
                notes = body,
                downloadUrl = finalDownloadUrl,
                releaseUrl = htmlUrl,
                channel = CHANNEL_GITHUB,
                channelLabel = channelLabel(CHANNEL_GITHUB),
                isPreview = isPrerelease,
                sha256 = sha256,
                publishedAtMillis = obj.get("published_at")?.stringValue?.let {
                    runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
                } ?: 0,
                versionCode = parseVersionCode(body),
            )
        }

        // versionCode 不同就按它（#1021）；同码或缺失时按语义版本号：同基号下正式版（6.3.0）始终高于
        // 预览版（6.3.0-beta.4），避免预览版晚于正式版发布时盖掉正式版；版本号相同时再按发布时间决胜。
        return candidates.maxWithOrNull(::compareInfo)
    }

    private fun fetchGithubRelease(): AppUpdateInfo =
        AppJson.parseToJsonElement(fetchText("https://api.github.com/repos/xjtu-dzhz/dzhz/releases/latest"))
            .jsonObject.toUpdateInfo()

    /** 同一时间只下一个安装包：连点两次不会两路同时写，第二次等第一次下完直接用它的结果。 */
    private val downloadLock = kotlinx.coroutines.sync.Mutex()

    /**
     * 下载安装包并核对 SHA-256。拿不到校验值（某个线路没给哈希）就不交给安装：
     * 装一个没核对过的安装包，等于把升级的安全交给了下载线路。
     *
     * 界面不直接调它，走 [UpdateDownloads]：下载要比弹窗活得久。断了再调一次会接着下，见 [PackageFetch]。
     * [beforeRequest] 每次发请求前调，抛异常就不发。
     */
    internal suspend fun download(
        context: Context,
        info: AppUpdateInfo,
        beforeRequest: () -> Unit = {},
        onProgress: (Float) -> Unit,
    ): File = downloadLock.withLock {
        withContext(Dispatchers.IO) {
            val expected = info.verifiedSha256
                ?: error(AppStrings.current.updateMissingChecksum)
            val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val safeVersion = info.version.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val target = File(updateDir, "xjtu-toolbox-$safeVersion.apk")
            // 名字带上校验值：同一版本换了包，不会接着旧的那一截下
            val partial = File(updateDir, "${target.name}.${expected.take(12)}.part")
            removeStalePackages(updateDir, keep = setOf(target.name, partial.name))
            // 上一次已经下好、核对过的同一个包：不再下一遍
            if (target.isFile && PackageFetch.sha256Hex(target) == expected) return@withContext target

            val pr = info.prNumber > 0
            PackageFetch(
                partial = partial,
                sha256 = expected,
                newCall = { request ->
                    client.newCall(if (pr) com.xjtu.toolbox.community.SecureGithubSession.get().authorize(request) else request)
                },
                beforeRequest = beforeRequest,
                refusal = { code -> AppStrings.current.updateGithubAuthRefused.takeIf { pr && code in listOf(401, 403) } },
                onProgress = onProgress,
            ).run((listOf(info.downloadUrl) + info.mirrors).filter { it.isNotBlank() }.distinct())
            if (pr) {
                try {
                    checkPrPackage(context, partial, info)
                } catch (e: IllegalStateException) {
                    partial.delete()
                    throw e
                }
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) error(AppStrings.current.updateSaveApkFailed)
            target
        }
    }

    /** 别的版本下到一半或装完留下的包，放过一天就清掉。 */
    private fun removeStalePackages(dir: File, keep: Set<String>) {
        val old = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        dir.listFiles().orEmpty().filter { it.name !in keep && it.lastModified() < old }.forEach { it.delete() }
    }

    /**
     * PR 测试包只能是「岱宗盒子 PR」这个应用，写着的编号和提交也要对得上：
     * 打包流程本身在 PR 里就能改，不能让它借这条路换掉别的应用。
     */
    private fun checkPrPackage(context: Context, apk: File, info: AppUpdateInfo) {
        val archive = context.packageManager.getPackageArchiveInfo(apk.path, 0) ?: error(AppStrings.current.updateInvalidApk)
        val inside = com.xjtu.toolbox.prwatch.InstalledPr.fromVersionName(archive.versionName)
        if (archive.packageName != PrBuild.PACKAGE || inside == null || PrBuild.label(inside.number, inside.sha) != info.version) {
            error(AppStrings.current.updateVersionMismatch(info.version))
        }
    }

    /** 本机上 [DEV_APP_PACKAGE] 的情况：没装 / 我们发布的 Dev 应用 / 同包名但签名不同的包。 */
    enum class DevAppState { NOT_INSTALLED, OFFICIAL, FOREIGN }

    /**
     * 只凭包名不能认定是「岱宗盒子 Dev」：同包名、别的签名的包（比如没有正式签名的本地自建包）也会占着它。
     * 官方 Dev 与主应用同一签名，签名对得上才算（主应用声明了 QUERY_ALL_PACKAGES，查得到）。
     */
    fun devAppState(context: Context): DevAppState {
        val pm = context.packageManager
        if (runCatching { pm.getPackageInfo(DEV_APP_PACKAGE, 0) }.isFailure) return DevAppState.NOT_INSTALLED
        return if (pm.checkSignatures(context.packageName, DEV_APP_PACKAGE) == android.content.pm.PackageManager.SIGNATURE_MATCH) {
            DevAppState.OFFICIAL
        } else {
            DevAppState.FOREIGN
        }
    }

    /** 打开「岱宗盒子 Dev」；没装、签名不符或打不开时返回 false。 */
    fun openDevApp(context: Context): Boolean {
        if (devAppState(context) != DevAppState.OFFICIAL) return false
        val intent = context.packageManager.getLaunchIntentForPackage(DEV_APP_PACKAGE) ?: return false
        return runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun requestInstallPermission(context: Context) {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun install(context: Context, apk: File) = context.startActivity(installIntent(context, apk))

    internal fun installIntent(context: Context, apk: File): Intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
        data = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        putExtra(Intent.EXTRA_RETURN_RESULT, false)
    }

    private fun JsonObject.toUpdateInfo(): AppUpdateInfo {
        val version = get("tag_name")?.stringValue?.removePrefix("v")
            ?: error(AppStrings.current.updateVersionMissing)
        val apkAsset = arr("assets")
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { asset ->
                asset.get("name")?.stringValue?.endsWith(".apk", ignoreCase = true) == true
            }
        val body = get("body")?.stringValue.orEmpty()
        return AppUpdateInfo(
            version = version,
            notes = body,
            versionCode = parseVersionCode(body),
            downloadUrl = apkAsset?.get("browser_download_url")?.stringValue
                ?: "https://github.com/xjtu-dzhz/dzhz/releases/download/v$version/app-release.apk",
            releaseUrl = get("html_url")?.stringValue.orEmpty(),
            channel = CHANNEL_GITHUB,
            channelLabel = channelLabel(CHANNEL_GITHUB),
            sha256 = apkAsset
                ?.get("digest")
                ?.stringValue
                ?.removePrefix("sha256:")
                ?.trim()
                ?.lowercase()
                ?.takeIf { it.length == 64 },
        )
    }
}
