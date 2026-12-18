package com.xjtu.toolbox.media

import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlinx.io.readByteArray

private const val DOWNLOAD_IDLE_MS = 45_000L

fun HttpRequestBuilder.downloadTimeout() = timeout {
    requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
    socketTimeoutMillis = DOWNLOAD_IDLE_MS
}

suspend fun ByteReadChannel.readDownloadBlock(limit: Long): ByteArray =
    withTimeoutOrNull(DOWNLOAD_IDLE_MS) { readRemaining(limit).readByteArray() }
        ?: throw IOException("下载连接超时")

/** The response stays attached to its Ktor statement until all bytes are verified and consumed. */
suspend fun ByteReadChannel.copyDownloadChunks(
    expectedBytes: Long?,
    write: suspend (bytes: ByteArray, offset: Long) -> Unit,
): Long {
    var received = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val bytes = readDownloadBlock(64L * 1024)
        if (bytes.isEmpty()) break
        check(expectedBytes == null || bytes.size <= expectedBytes - received) { "响应长度与下载内容不一致" }
        write(bytes, received)
        received += bytes.size
    }
    check(expectedBytes == null || received == expectedBytes) { "文件下载不完整" }
    currentCoroutineContext().ensureActive()
    return received
}
