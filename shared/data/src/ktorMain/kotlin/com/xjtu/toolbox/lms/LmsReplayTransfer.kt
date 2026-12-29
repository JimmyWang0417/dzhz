package com.xjtu.toolbox.lms

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.media.DownloadBodyPlan
import com.xjtu.toolbox.media.DownloadByteRange
import com.xjtu.toolbox.media.DownloadEngine
import com.xjtu.toolbox.media.DownloadOutcome
import com.xjtu.toolbox.media.DownloadRequest
import com.xjtu.toolbox.media.copyDownloadChunks
import com.xjtu.toolbox.media.downloadTimeout
import com.xjtu.toolbox.media.readDownloadBlock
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
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

// 新会话可能在旧会话尚未关闭文件句柄时重建队列，这里按文件路径串行化写入。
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

/** 队列仅持久化回放任务键，每次传输前都在当前会话中重新解析签名地址。 */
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

    private data class TransferPaths(val filePath: String, val output: Path, val partial: Path, val tag: Path)

    private data class ResumeState(val existing: Long, val validator: String?)

    private suspend fun transfer(
        request: DownloadRequest,
        onProgress: suspend (Long, Long) -> Unit,
    ): DownloadOutcome {
        requirePath(request.filePath)
        val paths = TransferPaths(
            filePath = request.filePath,
            output = Path(request.filePath),
            partial = Path("${request.filePath}.part"),
            tag = Path("${request.filePath}.part.tag"),
        )
        val completed = files.metadataOrNull(paths.output)?.takeIf { it.isRegularFile }?.size ?: 0L
        if (request.expectedSize > 0L && completed == request.expectedSize) {
            return DownloadOutcome(completed, completed)
        }
        // 在新文件完整就绪前绝不覆盖未校验的正式文件，仅 .part 参与续传。
        var resolved = resolveMedia(request.url)
        var refreshed = false
        var restarted = false
        while (true) {
            val state = readResumeState(paths)
            val attempt = runTransferAttempt(resolved, paths, state, onProgress)
            if (attempt is AttemptResult.Done) return attempt.outcome
            if (attempt is AttemptResult.RefreshSignature) {
                if (refreshed) throw IOException(SharedDataStrings.current.lmsReplayUrlExpired)
                requirePath(paths.filePath)
                resolved = resolveMedia(request.url)
                refreshed = true
                continue
            }
            if (restarted) break
            discardLocked(paths.filePath)
            restarted = true
        }
        throw IOException(SharedDataStrings.current.downloadResumeMismatch)
    }

    private sealed interface AttemptResult {
        data class Done(val outcome: DownloadOutcome) : AttemptResult
        data object Restart : AttemptResult
        data object RefreshSignature : AttemptResult
    }

    private suspend fun readResumeState(paths: TransferPaths): ResumeState {
        requirePath(paths.filePath)
        val length = files.metadataOrNull(paths.partial)?.size ?: 0L
        val validator = if (length > 0L) readValidator(paths.tag) else null
        return ResumeState(existing = if (validator != null) length else 0L, validator = validator)
    }

    private suspend fun runTransferAttempt(
        resolved: Url,
        paths: TransferPaths,
        state: ResumeState,
        onProgress: suspend (Long, Long) -> Unit,
    ): AttemptResult = try {
        val range = DownloadByteRange.requestHeaders(state.existing, state.validator)
        val outcome = requestMedia(resolved, paths.filePath, range) { response ->
            if (response.status.value == 401 || response.status.value == 403) throw SignatureRejected()
            receive(response, paths, state, onProgress)
        }
        if (outcome == null) {
            AttemptResult.Restart
        } else {
            commitPartialFile(paths)
            AttemptResult.Done(outcome)
        }
    } catch (_: SignatureRejected) {
        AttemptResult.RefreshSignature
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        // 部分 Ktor 异常信息包含签名 URL，对外统一抛出不含地址的提示。
        currentCoroutineContext().ensureActive()
        throw IOException(SharedDataStrings.current.lmsReplayUnfinished)
    }

    private suspend fun commitPartialFile(paths: TransferPaths) {
        requirePath(paths.filePath)
        files.atomicMove(paths.partial, paths.output)
        runCatching { files.delete(paths.tag) }
    }

    private class SignatureRejected : Exception()

    private suspend fun resolveMedia(key: String): Url = try {
        mediaUrl(resolve(key))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        throw IOException(SharedDataStrings.current.lmsReplayUrlUnavailable)
    }

    override suspend fun discardPartial(filePath: String) = ReplayWriters.use(filePath) { discardLocked(filePath) }

    private suspend fun discardLocked(filePath: String) {
        requirePath(filePath)
        files.delete(Path("$filePath.part"), mustExist = false)
        files.delete(Path("$filePath.part.tag"), mustExist = false)
    }

    private suspend fun requirePath(path: String) {
        currentCoroutineContext().ensureActive()
        if (!ownsPath(path)) throw CancellationException(SharedDataStrings.current.lmsReplayAccountSwitched)
    }

    private fun readValidator(path: Path): String? {
        val size = files.metadataOrNull(path)?.size ?: return null
        if (size !in 1L..1024L) return null
        return files.source(path).buffered().use { it.readByteArray().decodeToString().asValidator() }
    }

    private suspend fun receive(
        response: HttpResponse,
        paths: TransferPaths,
        state: ResumeState,
        progress: suspend (Long, Long) -> Unit,
    ): DownloadOutcome? {
        ensureIdentityEncoding(response)
        val etag = response.headers[HttpHeaders.ETag]?.takeIf(entityTag::matches)
        val lastModified = response.headers[HttpHeaders.LastModified]?.takeIf(httpDate::matches)
        val plan = DownloadByteRange.response(
            response.status.value,
            state.existing,
            response.headers[HttpHeaders.ContentRange],
            response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: -1L,
            etag,
            lastModified,
        )
        return when (plan) {
            DownloadBodyPlan.Restart -> null
            DownloadBodyPlan.HttpError -> throw IOException(SharedDataStrings.current.lmsReplayDownloadFailed)
            is DownloadBodyPlan.Complete -> resolveCompleted(plan, etag, lastModified, state.validator)
            is DownloadBodyPlan.Write -> writePlannedBody(response, paths, state.validator, plan, progress)
        }
    }

    private fun ensureIdentityEncoding(response: HttpResponse) {
        val contentEncoding = response.headers[HttpHeaders.ContentEncoding]
        if (contentEncoding != null && !contentEncoding.equals("identity", true)) {
            throw IOException(SharedDataStrings.current.lmsReplayUnsupportedEncoding)
        }
    }

    private fun resolveCompleted(
        plan: DownloadBodyPlan.Complete,
        etag: String?,
        lastModified: String?,
        oldTag: String?,
    ): DownloadOutcome? {
        // 仅靠 416 返回相同长度无法确认是同一资源版本。
        return if ((etag ?: lastModified) == oldTag) DownloadOutcome(plan.size, plan.size) else null
    }

    private suspend fun writePlannedBody(
        response: HttpResponse,
        paths: TransferPaths,
        oldTag: String?,
        plan: DownloadBodyPlan.Write,
        progress: suspend (Long, Long) -> Unit,
    ): DownloadOutcome? {
        if (plan.start > 0 && plan.validator != oldTag) return null
        rejectNonVideoMime(response)
        val channel = response.bodyAsChannel()
        val prefix = readAndVerifyPrefix(channel, plan)
        // 截断前先删除旧校验标签，避免崩溃后误续传错配内容。
        requirePath(paths.filePath)
        files.delete(paths.tag, mustExist = false)
        val downloaded = streamIntoPartial(paths, plan, oldTag, prefix, channel, progress)
        if (downloaded <= 0 || (plan.total >= 0 && plan.total != downloaded)) {
            throw IOException(SharedDataStrings.current.lmsReplayIncomplete)
        }
        return DownloadOutcome(downloaded, downloaded)
    }

    private fun rejectNonVideoMime(response: HttpResponse) {
        val mime = response.headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()
        if (mime?.startsWith("text/", true) == true || mime.equals("application/json", true)) {
            throw IOException(SharedDataStrings.current.lmsReplayNoVideo)
        }
    }

    private suspend fun readAndVerifyPrefix(channel: ByteReadChannel, plan: DownloadBodyPlan.Write): ByteArray {
        val prefix = if (plan.start == 0L) channel.readDownloadBlock(12L) else byteArrayOf()
        if (plan.start == 0L && !prefix.isMp4Header()) throw IOException(SharedDataStrings.current.lmsReplayNoVideo)
        val expected = plan.expectedBodyBytes.takeIf { it >= 0 }
        if (expected != null && prefix.size > expected) throw IOException(SharedDataStrings.current.lmsReplayLengthMismatch)
        return prefix
    }

    private suspend fun streamIntoPartial(
        paths: TransferPaths,
        plan: DownloadBodyPlan.Write,
        oldTag: String?,
        prefix: ByteArray,
        channel: ByteReadChannel,
        progress: suspend (Long, Long) -> Unit,
    ): Long {
        val expected = plan.expectedBodyBytes.takeIf { it >= 0 }
        var downloaded = plan.start
        files.sink(paths.partial, append = plan.start > 0L).buffered().use { sink ->
            persistValidatorTag(paths.tag, plan, oldTag)
            progress(downloaded, plan.total)
            requirePath(paths.filePath)
            sink.write(prefix)
            downloaded += prefix.size
            var lastProgress = TimeSource.Monotonic.markNow()
            channel.copyDownloadChunks(expected?.minus(prefix.size)) { bytes, _ ->
                requirePath(paths.filePath)
                sink.write(bytes)
                downloaded += bytes.size
                if (lastProgress.elapsedNow() >= 500.milliseconds) {
                    progress(downloaded, plan.total)
                    lastProgress = TimeSource.Monotonic.markNow()
                }
            }
        }
        return downloaded
    }

    private fun persistValidatorTag(tag: Path, plan: DownloadBodyPlan.Write, oldTag: String?) {
        val nextTag = plan.validator ?: oldTag?.takeIf { plan.start > 0L } ?: return
        files.sink(tag).buffered().use { it.write(nextTag.encodeToByteArray()) }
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
                    redirect = response.headers[HttpHeaders.Location] ?: throw IOException(SharedDataStrings.current.lmsReplayRedirectNoLocation)
                    null
                } else {
                    read(response)
                }
            }
            val location = redirect ?: return result
            require(location.none { it <= ' ' || it.isISOControl() || it == '\\' })
            target = resolveRedirectTarget(target, location)
        }
        throw IOException(SharedDataStrings.current.lmsReplayTooManyRedirects)
    }

    private fun resolveRedirectTarget(target: Url, location: String): Url = mediaUrl(
        URLBuilder(target).apply {
            parameters.clear()
            fragment = ""
        }.takeFrom(location).build().toString(),
    )
}

/** 任务存储不包含媒体地址、查询串或原始文件键。 */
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
    val activity = lmsReplayTaskActivity(key) ?: error(SharedDataStrings.current.lmsReplayInvalidTask)
    val replay = detail(activity)
    check(replay.id == activity)
    return (replay.replayVideos + replay.liveReplayVideos)
        .filter { lmsReplayTaskKey(activity, it) == key }
        .mapNotNull { it.fileDownloadUrl }
        .distinct()
        .singleOrNull()
        ?: error(SharedDataStrings.current.lmsReplayUnavailable)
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
        SharedDataStrings.current.lmsReplayInvalidUrl
    }
    val url = runCatching { Url(raw) }.getOrNull()
    val valid = url != null &&
        url.protocol == URLProtocol.HTTPS &&
        url.port == 443 &&
        url.user == null &&
        url.password == null &&
        url.host.any(Char::isLetter) &&
        '.' in url.host &&
        !url.host.endsWith(".local", true)
    require(valid) { SharedDataStrings.current.lmsReplayInvalidUrl }
    return requireNotNull(url)
}
