package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.util.toHex
import android.content.Context
import com.xjtu.toolbox.network.HttpClients
import kotlinx.coroutines.Dispatchers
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
    private var memory: Pair<String, MarketIndex>? = null

    private val client by lazy {
        HttpClients.base.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** 拉到的目录；[staleReason] 非空表示这次请求失败、用的是上次缓存，内容是失败原因。 */
    class Loaded(val index: MarketIndex, val staleReason: String? = null)

    /** 内存里已有的那份，进页面时先拿它垫上，不闪空态。 */
    fun cached(url: String): MarketIndex? = memory?.takeIf { it.first == url }?.second

    suspend fun load(context: Context, force: Boolean): Loaded = withContext(Dispatchers.IO) {
        val url = PluginSettings.indexUrl(context)
        if (!force) cached(url)?.let { return@withContext Loaded(it) }
        val disk = File(context.cacheDir, CACHE_FILE)
        val diskIndex = runCatching {
            disk.readText().takeIf { it.startsWith("$url\n") }?.substringAfter('\n')?.let(MarketIndexParser::parse)
        }.getOrNull()
        // 解析也在回退范围内：返回 200 却是登录页 / HTML 时同样退回上次的目录
        val (text, index) = try {
            val body = client.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("目录加载失败（HTTP ${r.code}）")
                r.body?.string().orEmpty()
            }
            body to MarketIndexParser.parse(body)
        } catch (e: IOException) {
            diskIndex?.let { return@withContext Loaded(it, failureReason(e) + "，显示的是上次的目录") }
            throw IOException(failureReason(e), e)
        }
        memory = url to index
        runCatching { disk.writeText("$url\n$text") }
        Loaded(index)
    }

    /** 下载插件包并核对整包 sha256；主地址失败依次试镜像。返回临时文件，交给 [PluginManager.inspectFile]。 */
    suspend fun download(context: Context, entry: MarketEntry): File = withContext(Dispatchers.IO) {
        require(entry.sha256.matches(Regex("[0-9a-f]{64}"))) { "目录里这个插件没给 sha256，不能安装" }
        var last: Throwable? = null
        for (url in listOf(entry.download) + entry.mirrors) {
            val temp = File(context.cacheDir, "plugin_import_market_${System.nanoTime()}.zip")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("下载失败（HTTP ${r.code}）")
                    val body = r.body ?: throw IOException("下载内容为空")
                    var total = 0L
                    body.byteStream().use { input ->
                        temp.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_PACKAGE_BYTES + 8L * 1024 * 1024) throw IOException("插件包大得离谱，已停止下载")
                                digest.update(buf, 0, n)
                                out.write(buf, 0, n)
                            }
                        }
                    }
                }
                val actual = digest.digest().toHex()
                if (actual != entry.sha256) throw IOException("插件包校验不符，可能被篡改或目录过期")
                return@withContext temp
            } catch (t: Throwable) {
                temp.delete()
                if (t is kotlinx.coroutines.CancellationException) throw t
                last = t
            }
        }
        throw last ?: IOException("下载失败")
    }

    /** 区分超时、连不上和 HTTP 错误；HTTP 错误的消息已带状态码。 */
    internal fun failureReason(e: IOException): String = when (e) {
        is java.net.SocketTimeoutException -> "目录请求超时"
        is java.net.UnknownHostException, is java.net.ConnectException -> "连不上插件市场"
        else -> e.message?.takeIf { it.startsWith("目录") } ?: "目录加载失败"
    }
}
