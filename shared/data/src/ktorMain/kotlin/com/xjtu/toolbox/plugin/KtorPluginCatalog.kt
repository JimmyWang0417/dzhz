package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.util.toHex
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlinx.io.IOException
import kotlinx.io.readByteArray

/** Only the engine is shared with other services. A custom catalog never gets campus cookies. */
internal class KtorPluginCatalog(engine: HttpClientEngine, read: () -> String?, write: (String) -> Unit) {
    private val client = HttpClient(engine) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 30_000
        }
    }

    val catalog = PluginCatalog(read, write, { error ->
        when (error) {
            is HttpRequestTimeoutException -> "目录请求超时"
            else -> error.message?.takeIf { it.startsWith("目录") } ?: "目录加载失败"
        }
    }) { url, accept ->
        val target = try {
            Url(url)
        } catch (_: IllegalArgumentException) {
            throw IOException("目录地址无效")
        }
        if (target.protocol != URLProtocol.HTTPS || target.host.isBlank() || target.user != null || target.password != null) {
            throw IOException("目录地址无效")
        }
        client.prepareGet(target) { header(HttpHeaders.Accept, accept) }.execute { response ->
            if (!response.status.isSuccess()) throw IOException("目录加载失败（HTTP ${response.status.value}）")
            val bytes = response.bodyAsChannel().readRemaining(MAX_PACKAGE_BYTES + 1).readByteArray()
            if (bytes.size > MAX_PACKAGE_BYTES) throw IOException("目录响应过大")
            bytes.decodeToString()
        }
    }

    suspend fun download(entry: MarketEntry): ByteArray = entry.downloadVerified(
        fetch = { url, limit -> fetchArchive(Url(url), limit) },
        digest = { casSha256(it).toHex() },
        discard = { /* In-memory archive has no file to remove. */ },
    )

    private suspend fun fetchArchive(initial: Url, limit: Long): ByteArray {
        var target = initial
        // Release assets can redirect to a CDN. Check each hop before issuing another GET.
        repeat(6) {
            require(target.protocol == URLProtocol.HTTPS && target.host.isNotBlank() &&
                target.user == null && target.password == null) { "插件下载地址无效" }
            val bytes = client.prepareGet(target).execute { response ->
                when (response.status.value) {
                    301, 302, 303, 307, 308 -> {
                        val location = response.headers[HttpHeaders.Location] ?: throw IOException("插件下载重定向无效")
                        target = URLBuilder(target).takeFrom(location).build()
                        null
                    }
                    200 -> {
                        val size = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                        if (size != null) checkPluginDownloadSize(size)
                        val data = response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
                        checkPluginDownloadSize(data.size.toLong())
                        if (size != null && data.size.toLong() != size) throw IOException("插件包下载不完整")
                        data
                    }
                    else -> throw IOException("下载失败（HTTP ${response.status.value}）")
                }
            }
            if (bytes != null) return bytes
        }
        throw IOException("插件下载重定向过多")
    }

    fun close() = client.close()
}
