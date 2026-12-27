package com.xjtu.toolbox.media

import com.xjtu.toolbox.network.l10n.NetworkStrings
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
        ?: throw IOException(NetworkStrings.current.downloadConnectionTimeout)

/** 分块读完整个响应并核对长度。要在 Ktor 的 `execute { }` 里调用：出了那个块，响应就关了。 */
suspend fun ByteReadChannel.copyDownloadChunks(
    expectedBytes: Long?,
    write: suspend (bytes: ByteArray, offset: Long) -> Unit,
): Long {
    var received = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val bytes = readDownloadBlock(64L * 1024)
        if (bytes.isEmpty()) break
        check(expectedBytes == null || bytes.size <= expectedBytes - received) { NetworkStrings.current.downloadLengthMismatch }
        write(bytes, received)
        received += bytes.size
    }
    check(expectedBytes == null || received == expectedBytes) { NetworkStrings.current.downloadIncomplete }
    currentCoroutineContext().ensureActive()
    return received
}
