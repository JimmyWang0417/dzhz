package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.bulletin.BulletinRules
import com.xjtu.toolbox.desktop.jiaocai1.desktopCacheRoot
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.isPrimitive
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeGet
import com.xjtu.toolbox.util.stringValue
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 桌面端更新：查 GitHub 发布列表；Windows 安装版可下载校验后直接装，其余（Linux 的 `.deb`、macOS 的 `.dmg`、免安装版）打开发布页。 */
internal object DesktopUpdate {

    const val REPO = "xjtu-dzhz/dzhz"

    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"

    /** 30 条足够找到最新一个带桌面产物的发布。 */
    const val RELEASES_API = "https://api.github.com/repos/$REPO/releases?per_page=30"

    private const val DOWNLOAD_PREFIX = "https://github.com/$REPO/releases/download/"
    private val SHA256 = Regex("[0-9a-f]{64}")

    private val osName = System.getProperty("os.name").orEmpty()
    private val onWindows = osName.startsWith("Windows", ignoreCase = true)
    private val onMac = osName.startsWith("Mac", ignoreCase = true)

    /** 本平台的安装包后缀：Windows `.exe`、macOS `.dmg`、其余 `.deb`。 */
    internal fun packageExtension(windows: Boolean, mac: Boolean = false): String = when {
        windows -> ".exe"
        mac -> ".dmg"
        else -> ".deb"
    }

    sealed interface CheckResult {
        data class Available(val release: DesktopRelease) : CheckResult

        data object UpToDate : CheckResult

        /** [reason] 是给人看的一句话。 */
        data class Failed(val reason: String) : CheckResult
    }

    internal data class DesktopRelease(
        val version: String,
        val notes: String,
        val releaseUrl: String,
        val packageUrl: String,
        /** 小写十六进制；发布页没给时为空，此时不自动安装。 */
        val sha256: String,
    ) {
        /** 只认本仓库发布页的直链与带校验值的包。 */
        val isVerifiable: Boolean get() = packageUrl.startsWith(DOWNLOAD_PREFIX) && SHA256.matches(sha256)
    }

    private val client: OkHttpClient by lazy {
        HttpClients.base.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** 装好的 Windows 版才能自己升级；从 IDE 跑的、免安装目录没有卸载程序，不算。 */
    private val isInstalledBuild: Boolean by lazy {
        onWindows && System.getProperty("jpackage.app-path")
            ?.let { File(it).resolveSibling("uninstall.exe").isFile } == true
    }

    fun canInstall(release: DesktopRelease): Boolean = isInstalledBuild && release.isVerifiable

    internal fun check(
        currentVersion: String = DesktopBuildConfig.VERSION_NAME,
        fetch: (String) -> String? = ::fetchReleasesJson,
    ): CheckResult {
        val body = try {
            fetch(RELEASES_API)
        } catch (e: Exception) {
            return CheckResult.Failed(DesktopStrings.current.updateConnectFailed(e.message ?: e::class.simpleName.orEmpty()))
        } ?: return CheckResult.Failed(DesktopStrings.current.updateEmptyResponse)

        return compare(body, currentVersion)
    }

    /** 挑最新一个带本平台安装包的正式版，与 [currentVersion] 比。 */
    internal fun compare(body: String, currentVersion: String, windows: Boolean = onWindows, mac: Boolean = onMac): CheckResult {
        val releases = runCatching { AppJson.parseToJsonElement(body) as? JsonArray }.getOrNull()
            ?: return CheckResult.Failed(DesktopStrings.current.updateInvalidResponse)
        val extension = packageExtension(windows, mac)

        val newest = releases.mapNotNull { it.takeIf { it.isObject }?.jsonObject?.let { obj -> parse(obj, extension) } }
            .maxWithOrNull { a, b -> BulletinRules.compareVersions(a.version, b.version) }
            ?: return CheckResult.Failed(DesktopStrings.current.updateNoPackageForOs(extension))
        return if (BulletinRules.compareVersions(currentVersion, newest.version) < 0) {
            CheckResult.Available(newest)
        } else {
            CheckResult.UpToDate
        }
    }

    private fun parse(obj: JsonObject, extension: String): DesktopRelease? {
        if (flag(obj.safeGet("draft")) || flag(obj.safeGet("prerelease"))) return null
        val version = text(obj.safeGet("tag_name")).removePrefix("v").trim().ifEmpty { return null }
        val asset = obj.arr("assets")
            ?.mapNotNull { it.takeIf { it.isObject }?.jsonObject }
            ?.firstOrNull { text(it.safeGet("name")).endsWith(extension, ignoreCase = true) }
            ?: return null
        return DesktopRelease(
            version = version,
            notes = text(obj.safeGet("body")),
            releaseUrl = text(obj.safeGet("html_url")).ifEmpty { RELEASES_PAGE },
            packageUrl = text(asset.safeGet("browser_download_url")),
            sha256 = text(asset.safeGet("digest")).removePrefix("sha256:").trim().lowercase(),
        )
    }

    /** 下载安装程序并校验；校验不过就删掉并抛 [IOException]。已下好的同一个包直接用。 */
    suspend fun download(release: DesktopRelease, onProgress: (Float) -> Unit): File {
        val strings = DesktopStrings.current
        require(release.isVerifiable) { strings.updateMissingDigest }
        val dir = File(desktopCacheRoot(), "update").apply { mkdirs() }
        val target = File(dir, "xjtu-dzhz-${release.sha256.take(16)}.exe")
        if (target.isFile && sha256(target) == release.sha256) return target
        dir.listFiles()?.forEach { it.delete() }

        val part = File(dir, target.name + ".part")
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            client.newCall(Request.Builder().url(release.packageUrl).header("User-Agent", userAgent).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException(strings.updateServerStatus(response.code))
                val body = response.body ?: throw IOException(strings.updateServerEmptyBody)
                val total = body.contentLength()
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            done += read
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                }
            }
            if (digest.digest().toHex() != release.sha256) throw IOException(strings.updateDigestMismatch)
            if (!part.renameTo(target)) throw IOException(strings.updateWriteFailed)
            return target
        } finally {
            part.delete()
        }
    }

    /** 拉起安装程序；它会等本进程退出、装完再打开新版。 */
    fun startInstaller(installer: File) {
        ProcessBuilder(installer.path, "/update").directory(installer.parentFile).start()
    }

    private val userAgent = "XJTUToolBox-desktop/${DesktopBuildConfig.VERSION_NAME}"

    private fun fetchReleasesJson(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", userAgent)
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException(DesktopStrings.current.updateServerStatus(response.code))
            response.body?.string()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }


    private fun text(element: JsonElement?): String =
        element?.takeIf { it.isPrimitive }?.stringValue.orEmpty()

    private fun flag(element: JsonElement?): Boolean = element.safeBoolean()
}
