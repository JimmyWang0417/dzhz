package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.app.l10n.AppStrings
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

    fun cached(url: String): MarketIndex? = catalog?.cached(url)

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
    private val SHA256_HEX = Regex("[0-9a-f]{64}")

    /** 下载插件包并核对整包 sha256；主地址失败依次试镜像。返回临时文件，交给 [PluginManager.inspectFile]。 */
    suspend fun download(context: Context, entry: MarketEntry): File = withContext(Dispatchers.IO) {
        entry.downloadVerified(fetch = { url, _ ->
            val temp = File(context.cacheDir, "plugin_import_market_${System.nanoTime()}.zip")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException(AppStrings.current.pluginMarketDownloadFailedHttp(r.code))
                    val body = r.body ?: throw IOException(AppStrings.current.pluginMarketDownloadEmpty)
                    var total = 0L
                    body.byteStream().use { input ->
                        temp.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                checkPluginDownloadSize(total)
                                digest.update(buf, 0, n)
                                out.write(buf, 0, n)
                            }
                        }
                    }
                }
                temp to digest.digest().toHex()
            } catch (t: Throwable) {
                temp.delete()
                throw t
            }
        }, digest = { it.second }, discard = { it.first.delete() }).first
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
        else -> e.message?.takeIf { it.startsWith("目录") } ?: AppStrings.current.pluginMarketLoadFailed // l10n-ignore — 匹配原始数据
    }
}
