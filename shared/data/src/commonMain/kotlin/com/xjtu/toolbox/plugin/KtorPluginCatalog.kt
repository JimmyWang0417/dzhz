package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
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

/** 仅与其他服务共享引擎；自定义目录绝不会拿到校园 Cookie。 */
class KtorPluginCatalog(
    engine: HttpClientEngine,
    read: () -> String?,
    write: (String) -> Unit,
    private val checkDestination: suspend (String) -> Unit = {},
) {
    private val client = HttpClient(engine) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 30_000
        }
    }

    val catalog = PluginCatalog(read, write, { error ->
        when (error) {
            is HttpRequestTimeoutException -> SharedDataStrings.current.pluginCatalogTimeout
            else -> error.message?.takeIf { it.startsWith(SharedDataStrings.current.pluginCatalogPrefix) } ?: SharedDataStrings.current.pluginCatalogLoadFailed
        }
    }) { url, accept ->
        val target = try {
            Url(url)
        } catch (_: IllegalArgumentException) {
            throw IOException(SharedDataStrings.current.pluginCatalogInvalidUrl)
        }
        if (!PluginRepoUrlParser.isSafePublicHttpsUrl(target.toString())) {
            throw IOException(SharedDataStrings.current.pluginCatalogInvalidUrl)
        }
        checkDestination(target.toString())
        client.prepareGet(target) { header(HttpHeaders.Accept, accept) }.execute { response ->
            if (!response.status.isSuccess()) throw IOException(SharedDataStrings.current.pluginCatalogLoadHttpFailed(response.status.value))
            val bytes = response.bodyAsChannel().readRemaining(MAX_PACKAGE_BYTES + 1).readByteArray()
            if (bytes.size > MAX_PACKAGE_BYTES) throw IOException(SharedDataStrings.current.pluginCatalogTooLarge)
            bytes.decodeToString()
        }
    }

    suspend fun download(entry: MarketEntry): ByteArray = entry.downloadVerified(
        fetch = { url, limit -> fetchArchive(Url(url), limit) },
        digest = { casSha256(it).toHex() },
        discard = { /* 内存归档无磁盘文件需要清理。 */ },
    )

    private suspend fun fetchArchive(initial: Url, limit: Long): ByteArray {
        var target = initial
        // 发布资源可能重定向到 CDN；发起下一次 GET 前先校验每一跳地址。
        repeat(6) {
            if (!PluginRepoUrlParser.isSafePublicHttpsUrl(target.toString())) {
                throw IOException(SharedDataStrings.current.pluginDownloadInvalidUrl)
            }
            checkDestination(target.toString())
            val bytes = client.prepareGet(target).execute { response ->
                when (response.status.value) {
                    301, 302, 303, 307, 308 -> {
                        val location = response.headers[HttpHeaders.Location] ?: throw IOException(SharedDataStrings.current.pluginDownloadInvalidRedirect)
                        target = URLBuilder(target).takeFrom(location).build()
                        null
                    }
                    200 -> {
                        val size = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                        if (size != null) checkPluginDownloadSize(size)
                        val data = response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
                        checkPluginDownloadSize(data.size.toLong())
                        if (size != null && data.size.toLong() != size) throw IOException(SharedDataStrings.current.pluginPackageIncomplete)
                        data
                    }
                    else -> throw IOException(SharedDataStrings.current.pluginDownloadHttpFailed(response.status.value))
                }
            }
            if (bytes != null) return bytes
        }
        throw IOException(SharedDataStrings.current.pluginDownloadTooManyRedirects)
    }

    fun close() = client.close()
}
