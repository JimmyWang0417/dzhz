package com.xjtu.toolbox.plugin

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

    fun close() = client.close()
}
