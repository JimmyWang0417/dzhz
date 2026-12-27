package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.calendar.CalendarImageSaveResult
import com.xjtu.toolbox.calendar.CalendarImageSource
import com.xjtu.toolbox.calendar.LoadedCalendarImage
import com.xjtu.toolbox.calendar.SchoolCalendarImage
import com.xjtu.toolbox.calendar.SchoolCalendarImages
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.media.ExportedFileHistory
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readBuffer
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray

private const val documentLimit = 8 * 1024 * 1024

/** Binding to the existing unauthenticated transport and private file I/O. */
internal object PhoneCalendarImages : CalendarImageSource {
    override suspend fun refresh(): List<SchoolCalendarImage> {
        val html = publicBytes(SchoolCalendarImages.PAGE_URL, referer = null).decodeToString()
        return withContext(Dispatchers.Default) {
            SchoolCalendarImages.parse(html).also(SchoolCalendarImages::rememberImages)
        }
    }

    override suspend fun load(image: SchoolCalendarImage): LoadedCalendarImage? = withContext(Dispatchers.IO) {
        val url = SchoolCalendarImages.imageUrl(image.url) ?: return@withContext null
        val name = "calendar-photo-" + casSha256(url.encodeToByteArray()).toHexString()
        val path = "${Host.directory}/$name"
        readPrivateFile(path, documentLimit)?.let { cached ->
            val bitmap = calendarBitmap(cached)
            if (bitmap != null) return@withContext LoadedCalendarImage(image, cached, bitmap, fromDisk = true)
        }
        val bytes = publicBytes(url, referer = SchoolCalendarImages.PAGE_URL)
        val bitmap = calendarBitmap(bytes) ?: return@withContext null
        currentCoroutineContext().ensureActive()
        runCatching { replacePrivateFile(path, bytes) }
        LoadedCalendarImage(image, bytes, bitmap)
    }

    private fun calendarBitmap(bytes: ByteArray) =
        decodeImageSize(bytes)?.let { size ->
            val longest = maxOf(size.width, size.height)
            decodeImage(bytes, size, longest / SchoolCalendarImages.previewSample(longest))
        }

    private suspend fun publicBytes(url: String, referer: String?): ByteArray =
        campusPublicClient.prepareGet(url) {
            referer?.let { header(HttpHeaders.Referrer, it) }
        }.execute { response ->
            check(response.status == HttpStatusCode.OK)
            val channel = response.bodyAsChannel()
            val bytes = channel.readBuffer(documentLimit + 1).readByteArray()
            check(bytes.isNotEmpty() && bytes.size <= documentLimit)
            bytes
        }
}

internal suspend fun exportCalendarImage(
    image: SchoolCalendarImage,
    bytes: ByteArray,
    files: ExportedFileHistory,
    isCurrent: () -> Boolean,
): CalendarImageSaveResult {
    if (!isCurrent()) return CalendarImageSaveResult.Cancelled
    val uri = withStagedExport(bytes) { token ->
        if (isCurrent()) Host.call("exportFile", token, image.fileName) else ""
    }
    currentCoroutineContext().ensureActive()
    if (uri.isEmpty() || !isCurrent()) return CalendarImageSaveResult.Cancelled
    return try {
        withContext(Dispatchers.IO) {
            files.record(
                DownloadedFile(image.fileName, image.mimeType, uri, Clock.System.now().toEpochMilliseconds(),
                    DownloadedFile.CATEGORY_OTHER, bytes.size.toLong()),
                isCurrent,
            )
        }
        if (isCurrent()) CalendarImageSaveResult.Saved else CalendarImageSaveResult.Cancelled
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        if (isCurrent()) CalendarImageSaveResult.SavedWithoutRecord else CalendarImageSaveResult.Cancelled
    }
}
