package com.xjtu.toolbox.lms

import com.xjtu.toolbox.media.DownloadBodyPlan
import com.xjtu.toolbox.media.DownloadByteRange
import com.xjtu.toolbox.media.DownloadEngine
import com.xjtu.toolbox.media.DownloadOutcome
import com.xjtu.toolbox.media.DownloadRequest
import com.xjtu.toolbox.media.copyDownloadChunks
import com.xjtu.toolbox.media.downloadTimeout
import com.xjtu.toolbox.media.readDownloadBlock
import com.xjtu.toolbox.auth.casSha256
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

// A new login can create another queue before the old session finishes closing its sink.
private object ReplayWriters {
    private class Slot(val mutex: Mutex = Mutex(), var users: Int = 0)
    private val guard = Mutex()
    private val slots = mutableMapOf<String, Slot>()

    suspend fun <T> use(path: String, block: suspend () -> T): T {
        val slot = guard.withLock { slots.getOrPut(path) { Slot() }.also { it.users++ } }
        try {
            return slot.mutex.withLock { block() }
        } finally {
            withContext(NonCancellable) {
                guard.withLock { if (--slot.users == 0) slots.remove(path) }
            }
        }
    }
}

/** The queue stores only a replay key. Resolve it in the current session before each attempt. */
internal class LmsReplayTransfer(
    private val client: HttpClient,
    private val resolve: suspend (String) -> String,
    private val ownsPath: (String) -> Boolean,
    private val files: FileSystem = SystemFileSystem,
) : DownloadEngine {
    override suspend fun download(
        request: DownloadRequest,
        onProgress: suspend (Long, Long) -> Unit,
    ): DownloadOutcome = ReplayWriters.use(request.filePath) { transfer(request, onProgress) }

    private suspend fun transfer(
        request: DownloadRequest,
        onProgress: suspend (Long, Long) -> Unit,
    ): DownloadOutcome {
        requirePath(request.filePath)
        val output = Path(request.filePath)
        val partial = Path("${request.filePath}.part")
        val tag = Path("${request.filePath}.part.tag")
        val completed = files.metadataOrNull(output)?.takeIf { it.isRegularFile }?.size ?: 0L
        if (request.expectedSize > 0L && completed == request.expectedSize) {
            return DownloadOutcome(completed, completed)
        }
        // Keep an unverified output untouched until the replacement is ready. Only .part can resume.
        var resolved = resolveMedia(request.url)
        var refreshed = false
        var restarted = false
        while (true) {
            requirePath(request.filePath)
            val length = files.metadataOrNull(partial)?.size ?: 0L
            val validator = if (length > 0) readValidator(tag) else null
            val existing = if (validator != null) length else 0L
            try {
                val outcome = requestMedia(resolved, request.filePath, DownloadByteRange.requestHeaders(existing, validator)) {
                    if (it.status.value == 401 || it.status.value == 403) throw SignatureRejected()
                    receive(it, request.filePath, partial, tag, existing, validator, onProgress)
                }
                if (outcome != null) {
                    requirePath(request.filePath)
                    files.atomicMove(partial, output)
                    runCatching { files.delete(tag) }
                    return outcome
                }
                if (restarted) break
                discardLocked(request.filePath)
                restarted = true
            } catch (_: SignatureRejected) {
                if (refreshed) throw IOException("回放地址已失效，可以继续下载")
                requirePath(request.filePath)
                resolved = resolveMedia(request.url)
                refreshed = true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Some Ktor exceptions include a signed URL in the message. Persist only a safe error.
                currentCoroutineContext().ensureActive()
                throw IOException("回放下载未完成，可以继续下载")
            }
        }
        throw IOException("服务器返回的续传内容和本地对不上")
    }

    private class SignatureRejected : Exception()

    private suspend fun resolveMedia(key: String): Url = try {
        mediaUrl(resolve(key))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        throw IOException("暂时无法获取回放地址，请返回课程后重试")
    }

    override suspend fun discardPartial(filePath: String) = ReplayWriters.use(filePath) { discardLocked(filePath) }

    private suspend fun discardLocked(filePath: String) {
        requirePath(filePath)
        files.delete(Path("$filePath.part"), mustExist = false)
        files.delete(Path("$filePath.part.tag"), mustExist = false)
    }

    private suspend fun requirePath(path: String) {
        currentCoroutineContext().ensureActive()
        if (!ownsPath(path)) throw CancellationException("回放下载所属账号已切换")
    }

    private fun readValidator(path: Path): String? {
        val size = files.metadataOrNull(path)?.size ?: return null
        if (size !in 1L..1024L) return null
        return files.source(path).buffered().use { it.readByteArray().decodeToString().asValidator() }
    }

    private suspend fun receive(
        response: HttpResponse,
        filePath: String,
        partial: Path,
        tag: Path,
        existing: Long,
        oldTag: String?,
        progress: suspend (Long, Long) -> Unit,
    ): DownloadOutcome? {
        val contentEncoding = response.headers[HttpHeaders.ContentEncoding]
        if (contentEncoding != null && !contentEncoding.equals("identity", true)) {
            throw IOException("回放响应编码不受支持")
        }
        val etag = response.headers[HttpHeaders.ETag]?.takeIf(entityTag::matches)
        val lastModified = response.headers[HttpHeaders.LastModified]?.takeIf(httpDate::matches)
        val plan = DownloadByteRange.response(
            response.status.value, existing,
            response.headers[HttpHeaders.ContentRange],
            response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L,
            etag, lastModified,
        )
        when (plan) {
            DownloadBodyPlan.Restart -> return null
            DownloadBodyPlan.HttpError -> throw IOException("回放下载失败")
            is DownloadBodyPlan.Complete -> {
                // A 416 with the same length alone cannot identify the representation.
                if ((etag ?: lastModified) != oldTag) return null
                return DownloadOutcome(plan.size, plan.size)
            }
            is DownloadBodyPlan.Write -> {
                if (plan.start > 0 && plan.validator != oldTag) return null
                val mime = response.headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()
                if (mime?.startsWith("text/", true) == true || mime.equals("application/json", true)) {
                    throw IOException("学校未返回视频")
                }
                val channel = response.bodyAsChannel()
                val prefix = if (plan.start == 0L) channel.readDownloadBlock(12L) else byteArrayOf()
                if (plan.start == 0L && !prefix.isMp4Header()) throw IOException("学校未返回视频")
                val expected = plan.expectedBodyBytes.takeIf { it >= 0 }
                if (expected != null && prefix.size > expected) throw IOException("回放长度不符")

                // Drop the previous tag before truncating. A crash can only force a clean restart.
                requirePath(filePath)
                files.delete(tag, mustExist = false)
                var downloaded = plan.start
                files.sink(partial, append = plan.start > 0L).buffered().use { sink ->
                    (plan.validator ?: oldTag?.takeIf { plan.start > 0L })?.let { nextTag ->
                        files.sink(tag).buffered().use { it.write(nextTag.encodeToByteArray()) }
                    }
                    progress(downloaded, plan.total)
                    requirePath(filePath)
                    sink.write(prefix)
                    downloaded += prefix.size
                    var lastProgress = TimeSource.Monotonic.markNow()
                    channel.copyDownloadChunks(expected?.minus(prefix.size)) { bytes, _ ->
                        requirePath(filePath)
                        sink.write(bytes)
                        downloaded += bytes.size
                        if (lastProgress.elapsedNow() >= 500.milliseconds) {
                            progress(downloaded, plan.total)
                            lastProgress = TimeSource.Monotonic.markNow()
                        }
                    }
                }
                if (downloaded <= 0 || (plan.total >= 0 && plan.total != downloaded)) {
                    throw IOException("回放下载不完整")
                }
                return DownloadOutcome(downloaded, downloaded)
            }
        }
    }

    private suspend fun <T : Any> requestMedia(
        initial: Url,
        filePath: String,
        range: Map<String, String>,
        read: suspend (HttpResponse) -> T?,
    ): T? {
        var target = initial
        repeat(5) {
            requirePath(filePath)
            var redirect: String? = null
            val result = client.prepareGet(target) {
                downloadTimeout()
                header(HttpHeaders.Accept, "*/*")
                header(HttpHeaders.AcceptEncoding, "identity")
                lmsVideoRequestHeaders(target.toString()).forEach { (name, value) -> header(name, value) }
                range.forEach { (name, value) -> header(name, value) }
            }.execute { response ->
                requirePath(filePath)
                if (response.status.value in redirectStatuses) {
                    redirect = response.headers[HttpHeaders.Location] ?: throw IOException("回放跳转缺少地址")
                    null
                } else {
                    read(response)
                }
            }
            val location = redirect ?: return result
            require(location.none { it <= ' ' || it.isISOControl() || it == '\\' })
            target = mediaUrl(URLBuilder(target).apply {
                parameters.clear()
                fragment = ""
            }.takeFrom(location).build().toString())
        }
        throw IOException("回放跳转次数过多")
    }
}

/** Task storage contains no media address, query, or original file key. */
internal fun lmsReplayTaskKey(activityId: Int, video: LmsReplayVideo): String? {
    val url = video.fileDownloadUrl ?: return null
    if (activityId <= 0) return null
    val videoKey = when {
        video.fileKey.isNotBlank() -> "file:${video.fileKey}"
        video.id > 0 -> "id:${video.id}"
        else -> "path:${replayDownloadKey(url).substringBefore('#')}"
    }
    return "lms-replay:$activityId:${casSha256(videoKey.encodeToByteArray()).toHexString()}"
}

internal fun lmsReplayTaskActivity(key: String): Int? =
    replayTaskPattern.matchEntire(key)?.groupValues?.get(1)?.toIntOrNull()

internal suspend fun resolveReplayDownload(key: String, detail: suspend (Int) -> LmsActivity): String {
    val activity = lmsReplayTaskActivity(key) ?: error("无效的回放任务")
    val replay = detail(activity)
    check(replay.id == activity)
    return (replay.replayVideos + replay.liveReplayVideos)
        .filter { lmsReplayTaskKey(activity, it) == key }
        .mapNotNull { it.fileDownloadUrl }.distinct().singleOrNull()
        ?: error("原课堂回放已不可用")
}

private val replayTaskPattern = Regex("lms-replay:([1-9][0-9]{0,9}):[0-9a-f]{64}")

private val redirectStatuses = setOf(301, 302, 303, 307, 308)
private val mp4InitialBoxes = setOf("ftyp", "free", "wide", "mdat", "moov", "styp", "skip", "uuid")

private fun ByteArray.isMp4Header() = size >= 8 && decodeToString(4, 8) in mp4InitialBoxes

private val entityTag = Regex(""""[a-zA-Z0-9:_=. -]{1,200}"""")
private val httpDate = Regex("[A-Z][a-z]{2}, [0-9]{2} [A-Z][a-z]{2} [0-9]{4} [0-9]{2}:[0-9]{2}:[0-9]{2} GMT")

private fun String.asValidator() = takeIf { entityTag.matches(it) || httpDate.matches(it) }

private fun mediaUrl(raw: String): Url {
    require(raw.startsWith("https://", ignoreCase = true) && raw.none { it <= ' ' || it.isISOControl() || it == '\\' }) {
        "回放地址无效"
    }
    val url = runCatching { Url(raw) }.getOrNull()
    require(url != null && url.protocol == URLProtocol.HTTPS && url.port == 443 &&
        url.user == null && url.password == null && url.host.any(Char::isLetter) && '.' in url.host &&
        !url.host.endsWith(".local", true)) { "回放地址无效" }
    return url
}
