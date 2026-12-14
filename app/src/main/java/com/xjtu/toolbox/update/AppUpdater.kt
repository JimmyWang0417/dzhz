package com.xjtu.toolbox.update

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 更新版本轨道：正式版 / 测试版 / 开发版。 */
enum class UpdateTrack(
    val key: String,
    val label: String,
    val description: String,
) {
    STABLE("stable", "正式版 (Stable)", "经过完整测试的稳定版本，推荐日常使用"),
    BETA("beta", "测试版 (Beta)", "每 2 天定时同步的测试版本，尝鲜新功能，相对稳定"),
    DEV("dev", "开发版 (Dev)", "每次提交自动构建的调试包，仅托管在 GitHub（体积较大、可能卡顿或不稳定）"),
    ;

    val includesBeta: Boolean get() = this == BETA || this == DEV
    val includesDev: Boolean get() = this == DEV

    /**
     * 是否读 Cloudflare 上的 `preview.json`。
     * 那份清单装的是 beta：dev 只挂 GitHub Releases、不传 R2，所以 DEV 轨道不能把它并进候选，
     * 否则同核心的 beta 会按语义号（dev < beta）把更靠前的 dev 顶掉。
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
    }
}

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
)

/** Cloudflare R2 上的 stable.json / preview.json 结构。 */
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
    @Suppress("UNUSED_PARAMETER")
    fun releasesPageUrl(channel: String): String = "https://github.com/xjtu-dzhz/dzhz/releases/latest"

    /**
     * 拉当前渠道的最新 Release，不跟本机版本比。
     * 强制更新点「立即更新」必须走这条：公告已经认定要升，再过滤一次会误报「暂未查到」。
     */
    suspend fun fetchLatest(
        channel: String,
        track: UpdateTrack = UpdateTrack.STABLE,
    ): AppUpdateInfo = withContext(Dispatchers.IO) {
        if (normalizeChannel(channel) == CHANNEL_GITHUB) {
            fetchGithubLatest(track)
        } else {
            val r2 = fetchCloudflareLatest(track.readsPreviewManifest)
            if (track.includesDev) {
                // dev 仅托管在 GitHub Releases（不传 Cloudflare R2），因此需额外查 GitHub 并与 R2 结果取新者。
                // R2 这边只贡献 stable.json：dev 轨道不读 preview.json，那份是 beta 的清单。
                val gh = fetchFallbackLatest(UpdateTrack.DEV)
                pickNewerUpdateInfo(r2, gh) ?: error("检查更新失败")
            } else {
                r2 ?: fetchFallbackLatest(track) ?: error("检查更新失败")
            }
        }
    }

    /** 兼容旧签名：includePreview=true 对应 [UpdateTrack.BETA]。 */
    suspend fun fetchLatest(
        channel: String,
        includePreview: Boolean,
    ): AppUpdateInfo = fetchLatest(channel, if (includePreview) UpdateTrack.BETA else UpdateTrack.STABLE)

    private suspend fun fetchFallbackLatest(track: UpdateTrack): AppUpdateInfo? =
        runCatching { fetchGithubLatest(track) }.getOrNull()

    internal fun pickNewerUpdateInfo(a: AppUpdateInfo?, b: AppUpdateInfo?): AppUpdateInfo? =
        listOfNotNull(a, b).maxWithOrNull { x, y ->
            val cmp = BulletinRules.compareVersions(x.version, y.version)
            if (cmp != 0) cmp else x.publishedAtMillis.compareTo(y.publishedAtMillis)
        }

    /** 清单不可用或字段非法时返回 null，交给 GitHub 兜底。 */
    private fun fetchCloudflareLatest(includePreview: Boolean): AppUpdateInfo? {
        val stable = fetchManifest("$R2_BASE_URL/stable.json")
        val preview = if (includePreview) fetchManifest("$R2_BASE_URL/preview.json") else null
        return pickNewestManifest(stable, preview)?.toUpdateInfo(CHANNEL_CLOUDFLARE)
    }

    internal fun pickNewestManifest(a: UpdateManifest?, b: UpdateManifest?): UpdateManifest? =
        listOfNotNull(a, b).maxWithOrNull { x, y ->
            // 按语义版本号优先（同基号下正式版 6.3.0 > 预览版 6.3.0-beta.4），
            // 避免预览版晚于正式版发布时盖掉正式版；同版本再按发布时刻比较。
            val cmp = BulletinRules.compareVersions(x.versionName, y.versionName)
            if (cmp != 0) cmp else x.publishedAtMillis().compareTo(y.publishedAtMillis())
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
            if (!response.isSuccessful) error("服务器响应 ${response.code}")
            response.body?.string() ?: error("服务器没有返回内容")
        }

    /** 仅当远端版本比本机新时返回，给设置里「检查更新」用。 */
    suspend fun check(
        channel: String,
        track: UpdateTrack = UpdateTrack.STABLE,
    ): AppUpdateInfo? {
        val latest = fetchLatest(channel, track)
        return latest.takeIf {
            isNewerUpdate(BuildConfig.VERSION_NAME, it, track)
        }
    }

    /** 兼容旧签名：includePreview=true 对应 [UpdateTrack.BETA]。 */
    suspend fun check(
        channel: String,
        includePreview: Boolean,
    ): AppUpdateInfo? = check(channel, if (includePreview) UpdateTrack.BETA else UpdateTrack.STABLE)

    /**
     * 远端是否比本机新。
     *
     * [UpdateTrack.DEV] 下，同一核心版本的 dev 一律比 beta 新：beta 是从 dev 某次提交切出来的
     * 快照，同核心内 dev 只会更靠前。这条只影响「本机装的是 beta、切到 dev 轨道」的场景，
     * 跨核心仍按核心号比。语义号比较器把 dev 排在 beta 前面（dev < beta），公告也在用它，
     * 所以在这里单独处理，不去改 [BulletinRules.compareVersions]。
     */
    internal fun isNewerUpdate(
        current: String,
        candidate: AppUpdateInfo,
        track: UpdateTrack = UpdateTrack.STABLE,
        localCommitMillis: Long = BuildConfig.SOURCE_COMMIT_MILLIS,
    ): Boolean {
        if (track == UpdateTrack.DEV) {
            newerThanLocalBuild(current, candidate, localCommitMillis)?.let { return it }
            compareDevAheadOfBeta(current, candidate.version)?.let { return it < 0 }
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

    /**
     * 同核心、两边都带预发布后缀时按「dev 比 beta 新」给序；跨核心或有一边是正式版时返回 null，
     * 交给语义号比较（正式版同核心仍高于任何预发布版）。
     */
    private fun compareDevAheadOfBeta(current: String, candidate: String): Int? {
        val a = current.trim()
        val b = candidate.trim()
        val dashA = a.indexOf('-')
        val dashB = b.indexOf('-')
        if (dashA < 0 || dashB < 0) return null
        if (a.substring(0, dashA) != b.substring(0, dashB)) return null
        val stageA = a.substring(dashA + 1).substringBefore('.').lowercase()
        val stageB = b.substring(dashB + 1).substringBefore('.').lowercase()
        return when {
            stageA == "dev" && stageB == "beta" -> 1   // 本机是 dev、候选是 beta：候选更旧
            stageA == "beta" && stageB == "dev" -> -1  // 本机是 beta、候选是 dev：候选更新
            else -> null
        }
    }

    internal fun isDevPrerelease(version: String, tagName: String = ""): Boolean {
        val v = version.trim().lowercase()
        val t = tagName.trim().lowercase()
        return "-dev." in v || v.endsWith("-dev") || t.startsWith("dev-")
    }

    /**
     * 预发布版在当前轨道里该不该进候选；该进就返回版本号（CI 约定 name 是完整版本号，
     * 如 6.3.1-beta.1 / 6.3.1-dev.1），不该进返回 null。
     *
     * DEV 轨道只收 dev：beta 是 dev 某次提交切出来的快照，同核心内比最新的 dev 旧，
     * 放进候选会被语义号（dev < beta）顶掉，表现为「dev 新版本检测不到」和 beta/dev 之间横跳。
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
        val isDev = isDevPrerelease(name, tagName)
        if (isDev && !track.includesDev) return null
        if (!isDev && track == UpdateTrack.DEV) return null
        return name
    }

    /** 兼容旧签名：includePreview=true 对应 [UpdateTrack.BETA]。 */
    fun pickRelease(
        releases: JsonArray,
        currentVersion: String,
        includePreview: Boolean = false,
    ): AppUpdateInfo? = pickRelease(
        releases = releases,
        currentVersion = currentVersion,
        track = if (includePreview) UpdateTrack.BETA else UpdateTrack.STABLE,
    )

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
                // 正式版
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
            )
        }

        // 按语义版本号选最新：同基号下正式版（6.3.0）始终高于预览版（6.3.0-beta.4），
        // 避免预览版晚于正式版发布时盖掉正式版；版本号相同时再按发布时间决胜。
        return candidates.maxWithOrNull { a, b ->
            val cmp = BulletinRules.compareVersions(a.version, b.version)
            if (cmp != 0) cmp else a.publishedAtMillis.compareTo(b.publishedAtMillis)
        }
    }

    private fun fetchGithubRelease(): AppUpdateInfo =
        AppJson.parseToJsonElement(fetchText("https://api.github.com/repos/xjtu-dzhz/dzhz/releases/latest"))
            .jsonObject.toUpdateInfo()

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 同一时间只下一个安装包：连点两次不会两路同时写，第二次等第一次下完直接用它的结果。 */
    private val downloadLock = kotlinx.coroutines.sync.Mutex()

    /**
     * 下载安装包并核对 SHA-256。拿不到校验值（某个线路没给哈希）就不交给安装：
     * 装一个没核对过的安装包，等于把升级的安全交给了下载线路。取消（离开页面、点停止）会立刻断开连接。
     */
    suspend fun download(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (Float) -> Unit,
    ): File = downloadLock.withLock {
        withContext(Dispatchers.IO) {
            val expected = info.sha256?.trim()?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                ?: error("这个版本没有安装包校验值，为安全起见不安装；可以换个下载线路再试")
            val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val safeVersion = info.version.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val target = File(updateDir, "xjtu-toolbox-$safeVersion.apk")
            // 上一次已经下好、核对过的同一个包：不再下一遍
            if (target.isFile && sha256Hex(target) == expected) return@withContext target
            val partial = File(updateDir, "${target.name}.${System.nanoTime()}.part")

            val urls = (listOf(info.downloadUrl) + info.mirrors)
                .filter { it.isNotBlank() }
                .distinct()
            var lastError: Exception? = null
            try {
                for (url in urls) {
                    try {
                        downloadTo(url, partial, onProgress)
                        if (partial.length() < 100_000L || partial.inputStream().use {
                                it.read() != 0x50 || it.read() != 0x4B
                            }) {
                            error("下载内容不是有效安装包")
                        }
                        if (sha256Hex(partial) != expected) error("安装包 SHA-256 校验失败")
                        lastError = null
                        break
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("AppUpdater", "下载失败，尝试下一个源: $url", e)
                        lastError = e
                        partial.delete()
                    }
                }
                if (lastError != null || !partial.exists()) throw lastError ?: IllegalStateException("下载失败")
                if (target.exists()) target.delete()
                if (!partial.renameTo(target)) error("无法保存安装包")
            } finally {
                partial.delete()
            }
            withContext(Dispatchers.Main) { com.xjtu.toolbox.platform.showBriefMessage("安装包 SHA-256 校验通过") }
            target
        }
    }

    /** 边下边看协程还在不在：取消时断开连接，不在后台把整个安装包下完。 */
    private suspend fun downloadTo(
        url: String,
        partial: File,
        onProgress: (Float) -> Unit,
    ) {
        val call = client.newCall(Request.Builder().url(url).build())
        val job = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
        val cancelHook = job?.invokeOnCompletion { if (job.isCancelled) call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) error("下载失败（${response.code}）")
                val body = response.body ?: error("下载内容为空")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var downloaded = 0L
                        while (true) {
                            job?.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            downloaded += count
                            if (total > 0) onProgress(downloaded.toFloat() / total)
                        }
                    }
                }
            }
        } catch (e: java.io.IOException) {
            job?.ensureActive()
            throw e
        } finally {
            cancelHook?.dispose()
        }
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

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        context.startActivity(
            Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                data = uri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                putExtra(Intent.EXTRA_RETURN_RESULT, false)
            }
        )
    }

    private fun JsonObject.toUpdateInfo(): AppUpdateInfo {
        val version = get("tag_name")?.stringValue?.removePrefix("v")
            ?: error("版本信息缺失")
        val apkAsset = arr("assets")
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { asset ->
                asset.get("name")?.stringValue?.endsWith(".apk", ignoreCase = true) == true
            }
        return AppUpdateInfo(
            version = version,
            notes = get("body")?.stringValue.orEmpty(),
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
