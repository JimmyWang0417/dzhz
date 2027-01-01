package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.util.toHex
import android.content.Context
import com.xjtu.toolbox.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 在线市场：拉目录、下载插件包。
 *
 * 目录先进内存，再落一份到 cacheDir：非 Wi-Fi 且开了「只在 Wi-Fi 下加载」时用上一份，
 * 断网也能先看到列表。插件包下到 `plugin_import_` 前缀的临时文件，和「清空插件缓存」一致。
 */
internal object PluginMarket {
    private const val CACHE_FILE = "plugin_market_index.json"

    @Volatile
    private var catalog: PluginCatalog? = null

    private val client by lazy {
        HttpClients.base.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** 内存里已有的那份，进页面时先拿它垫上，不闪空态。 */
    fun cached(): MarketIndex? = catalog?.cached(PluginCatalogSettings.url)

    private fun catalog(context: Context): PluginCatalog = catalog ?: synchronized(this) {
        catalog ?: run {
            val disk = File(context.cacheDir, CACHE_FILE)
            PluginCatalog({ disk.readText() }, { disk.writeText(it) }, ::failureReason) { url, accept ->
                client.newCall(Request.Builder().url(url).header("Accept", accept).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException(AppStrings.current.pluginMarketLoadFailedHttp(r.code))
                    r.body?.string().orEmpty()
                }
            }.also { catalog = it }
        }
    }

    suspend fun load(context: Context, force: Boolean): PluginCatalog.Loaded = withContext(Dispatchers.IO) {
        catalog(context).load(PluginCatalogSettings.url, force)
    }

    private const val MAX_DOWNLOAD_BYTES = MAX_PACKAGE_BYTES + 8L * 1024 * 1024

    // DEX v2 offers host-rendered pages, theme tokens and signed package-file reads through
    // PluginPage / PluginContext. It has no v3 invoke or permission-grant path.
    internal fun androidHostEnvironment(
        hostVersionCode: Int = com.xjtu.toolbox.BuildConfig.VERSION_CODE,
    ): PluginHostEnvironment = PluginHostEnvironment(
        platform = "android",
        supportedRuntimes = setOf("dex", "web", "web-ui", "declarative"),
        hostVersionCode = hostVersionCode,
        supportedCapabilities = setOf("core.ui", "core.pkg_file"),
        jsEnabledByChannel = false,
        capabilityRuntimes = setOf("dex"),
    )

    internal fun incompatibility(entry: MarketEntry): ArtifactSelectionResult.Incompatible? =
        MarketArtifactSelector.select(entry, androidHostEnvironment()) as? ArtifactSelectionResult.Incompatible

    internal fun resolveDownloadArtifact(
        entry: MarketEntry,
        env: PluginHostEnvironment = androidHostEnvironment(),
    ): MarketArtifact = when (val selection = MarketArtifactSelector.select(entry, env)) {
        is ArtifactSelectionResult.Selected -> selection.artifact
        is ArtifactSelectionResult.Incompatible -> when (selection.reasonCode) {
            "missing_sha256" -> throw IllegalArgumentException(AppStrings.current.pluginMarketMissingSha256)
            else -> throw IOException(selection.message)
        }
    }

    /** 下载插件包并核对整包 sha256；主地址失败依次试镜像。返回临时文件，交给 [PluginManager.inspectFile]。 */
    suspend fun download(context: Context, entry: MarketEntry): File = withContext(Dispatchers.IO) {
        val target = resolveDownloadArtifact(entry)
        val urls = (listOf(target.download) + target.mirrors).filter { PluginRepoUrlParser.isSafePublicHttpsUrl(it) }
        if (urls.isEmpty()) throw IOException(AppStrings.current.pluginMarketDownloadFailed)
        var last: Exception? = null
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            try {
                return@withContext downloadCandidate(context, url, target.sha256)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                last = failure
            }
        }
        throw last ?: IOException(AppStrings.current.pluginMarketDownloadFailed)
    }

    private suspend fun downloadCandidate(context: Context, url: String, expectedSha256: String): File {
        val temp = File(context.cacheDir, "plugin_import_market_${System.nanoTime()}.zip")
        try {
            val actual = streamToFileWithDigest(url, temp)
            currentCoroutineContext().ensureActive()
            if (actual != expectedSha256) throw IOException(AppStrings.current.pluginMarketShaMismatch)
            return temp
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    private suspend fun streamToFileWithDigest(url: String, target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException(AppStrings.current.pluginMarketDownloadFailedHttp(r.code))
            val body = r.body ?: throw IOException(AppStrings.current.pluginMarketDownloadEmpty)
            var total = 0L
            body.byteStream().use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_DOWNLOAD_BYTES) throw IOException(AppStrings.current.pluginMarketTooLarge)
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
        }
        return digest.digest().toHex()
    }

    /** 区分超时、连不上和 HTTP 错误；HTTP 错误的消息已带状态码。 */
    internal fun failureReason(e: IOException): String = when (e) {
        is java.net.SocketTimeoutException -> AppStrings.current.pluginMarketTimeout
        is java.net.UnknownHostException, is java.net.ConnectException -> AppStrings.current.pluginMarketOffline
        else -> e.message?.takeIf { it.startsWith("目录") } ?: AppStrings.current.pluginMarketLoadFailed // l10n-ignore
    }
}
