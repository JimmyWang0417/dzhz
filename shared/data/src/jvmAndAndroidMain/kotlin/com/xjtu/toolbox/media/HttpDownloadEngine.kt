package com.xjtu.toolbox.media

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.network.HttpClients
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * 下载执行器（Android、桌面、服务端共用这一份）：HTTP 断点续传，写到本地文件。
 *
 * - 没下完的写在 `<文件>.part`，旁边 `<文件>.part.tag` 记着服务器给的 ETag / Last-Modified；
 *   续传带 `Range` + `If-Range`，服务器上的文件换了就回整份 200，从头写。
 * - 206 核对 `Content-Range` 的起点，416 核对总大小，对不上就丢掉临时文件从头下一次。
 * - 写完核对字节数等于总大小，才把 `.part` 换成正式文件名——正式路径上有文件就是完整的。
 * - 读超时 [READ_TIMEOUT_S] 秒：网断了、认证掉了会在这之后失败，而不是一直卡在「下载中」占着名额。
 * - 协程被取消时同时取消底层请求，卡在读上的线程马上退出，抛 `CancellationException`。
 */
class HttpDownloadEngine(
    private val client: OkHttpClient = defaultClient,
) : DownloadEngine {

    override suspend fun download(
        request: DownloadRequest,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        val file = File(request.filePath)
        file.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
        val part = File(partPathOf(request.filePath))
        val tag = File(tagPathOf(request.filePath))
        // 旧版本直接写在正式路径上：管理器只会让没下完的任务进来，那份文件就是半截，挪过去接着续
        if (!part.exists() && file.exists()) file.renameTo(part)

        var restarted = false
        while (true) {
            when (val r = transfer(request.url, part, tag, onProgress)) {
                is Transfer.Done -> {
                    if (r.total >= 0 && r.downloaded != r.total) {
                        throw IOException(SharedDataStrings.current.downloadIncompleteBytes(r.downloaded, r.total))
                    }
                    if (file.exists()) file.delete()
                    if (!part.renameTo(file)) throw IOException(SharedDataStrings.current.downloadRenameFailed)
                    tag.delete()
                    return@withContext DownloadOutcome(r.downloaded, if (r.total >= 0) r.total else r.downloaded)
                }
                Transfer.Restart -> {
                    // 本地半截和服务器对不上：丢掉从头来，只来一次，免得服务器一直乱回时死循环
                    if (restarted) throw IOException(SharedDataStrings.current.downloadResumeMismatch)
                    restarted = true
                    part.delete()
                    tag.delete()
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw IllegalStateException()
    }

    override suspend fun discardPartial(filePath: String) = withContext(Dispatchers.IO) {
        File(partPathOf(filePath)).delete()
        File(tagPathOf(filePath)).delete()
        Unit
    }

    private sealed interface Transfer {
        data class Done(val downloaded: Long, val total: Long) : Transfer
        data object Restart : Transfer
    }

    private suspend fun transfer(
        url: String,
        part: File,
        tag: File,
        onProgress: suspend (Long, Long) -> Unit,
    ): Transfer {
        val existing = if (part.exists()) part.length() else 0L
        val validator = if (existing > 0 && tag.exists()) tag.readText().trim().ifEmpty { null } else null
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "*/*")
            .header("User-Agent", "XJTUToolbox/1.0")
        // 学堂视频和播放器带同样的 Origin / Referer，否则回 403（见 lmsVideoRequestHeaders）
        com.xjtu.toolbox.lms.lmsVideoRequestHeaders(url).forEach { (k, v) -> builder.header(k, v) }
        if (existing > 0) {
            builder.header("Range", "bytes=$existing-")
            validator?.let { builder.header("If-Range", it) }
        }
        return client.newCall(builder.build()).executeCancellable { response ->
            when {
                // 本地已经够长，Range 越界：总大小对得上就是完整的，否则本地那份不对
                response.code == 416 && existing > 0 -> {
                    val total = response.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull()
                    if (total == existing) Transfer.Done(existing, existing) else Transfer.Restart
                }
                !response.isSuccessful -> throw IOException("HTTP ${response.code}: ${response.message}")
                else -> receive(response, part, tag, existing, onProgress)
            }
        }
    }

    private suspend fun receive(
        response: Response,
        part: File,
        tag: File,
        existing: Long,
        onProgress: suspend (Long, Long) -> Unit,
    ): Transfer {
        // 服务器不认 Range（或 If-Range 发现文件换了）会回整个文件（200），这时必须从头写
        val resumed = existing > 0 && response.code == 206
        val range = response.header("Content-Range")
        if (resumed) {
            val start = range?.substringAfter("bytes ", "")?.substringBefore('-')?.toLongOrNull()
            if (start != existing) return Transfer.Restart
        }
        val startBytes = if (resumed) existing else 0L
        val total = range?.substringAfter('/', "")?.toLongOrNull()
            ?: response.body.contentLength().takeIf { it >= 0 }?.let { startBytes + it }
            ?: -1L
        // 强校验头才能拿来做 If-Range（弱 ETag 不行）
        val validator = response.header("ETag")?.takeIf { !it.startsWith("W/") } ?: response.header("Last-Modified")
        var downloaded = startBytes
        RandomAccessFile(part, "rw").use { output ->
            // 先丢弃旧版本内容。发布新校验头后，首次进度回调就可能挂起或取消。
            if (resumed) output.seek(startBytes) else output.setLength(0)
            if (validator != null) tag.writeText(validator) else tag.delete()
            onProgress(startBytes, total)
            response.body.byteStream().use { input ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                var lastProgressAt = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n == -1) break
                    output.write(buffer, 0, n)
                    downloaded += n
                    val now = System.currentTimeMillis()
                    if (now - lastProgressAt > PROGRESS_INTERVAL_MS) {
                        onProgress(downloaded, total)
                        lastProgressAt = now
                    }
                }
            }
        }
        return Transfer.Done(downloaded, total)
    }

    companion object {
        const val READ_TIMEOUT_S = 45L
        private const val COPY_BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 500L

        private val defaultClient: OkHttpClient by lazy {
            HttpClients.base.newBuilder()
                .connectTimeout(30, TimeUnit.SECONDS)
                // 单次读的空闲超时，不是总时长：大文件照样能下完，断网则在这之后失败
                .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build()
        }

        fun partPathOf(filePath: String) = "$filePath.part"
        fun tagPathOf(filePath: String) = "$filePath.part.tag"
    }
}

/**
 * 执行请求并在协程取消时取消它：卡在读上的线程会因为连接被关而马上抛出，
 * 这时把 IO 异常换成取消，调用方据此记成「暂停」而不是「失败」。
 */
private suspend fun <T> Call.executeCancellable(block: suspend (Response) -> T): T = coroutineScope {
    val call = this@executeCancellable
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            call.cancel()
        }
    }
    try {
        call.execute().use { block(it) }
    } catch (e: IOException) {
        currentCoroutineContext().ensureActive()
        throw e
    } finally {
        watcher.cancel()
    }
}
