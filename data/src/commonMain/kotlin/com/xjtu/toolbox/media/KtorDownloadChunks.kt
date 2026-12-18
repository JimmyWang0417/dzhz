package com.xjtu.toolbox.media

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.readByteArray

/** The response stays attached to its Ktor statement until all bytes are verified and consumed. */
internal suspend fun ByteReadChannel.copyDownloadChunks(
    expectedBytes: Long?,
    write: suspend (bytes: ByteArray, offset: Long) -> Unit,
): Long {
    var received = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val bytes = readRemaining(64L * 1024).readByteArray()
        if (bytes.isEmpty()) break
        check(expectedBytes == null || bytes.size <= expectedBytes - received) { "响应长度与下载内容不一致" }
        write(bytes, received)
        received += bytes.size
    }
    check(expectedBytes == null || received == expectedBytes) { "文件下载不完整" }
    currentCoroutineContext().ensureActive()
    return received
}
