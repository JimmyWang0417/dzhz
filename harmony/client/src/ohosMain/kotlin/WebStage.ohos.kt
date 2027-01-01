@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.browser.browserDownloadResult
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.media.ExportedFileHistory
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.util.safeDocumentName
import com.xjtu.toolbox.zyxf.isHtmlDisguisedAsFile
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.*
import platform.posix.*
import kotlin.time.Clock

private val webToken = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")

internal fun validWebStage(token: String, name: String) =
    webToken.matches(token) && name == safeDocumentName(name)

private fun webFileSize(path: String): Long {
    val fd = open(path, O_RDONLY or O_NOFOLLOW)
    check(fd >= 0)
    try {
        val size = lseek(fd, 0, SEEK_END)
        check(size > 0 && lseek(fd, 0, SEEK_SET) == 0L)
        val head = ByteArray(minOf(size, 256L).toInt())
        check(head.usePinned { read(fd, it.addressOf(0), head.size.toULong()) } == head.size.toLong())
        check(!isHtmlDisguisedAsFile("", null, head))
        return size
    } finally { close(fd) }
}

internal suspend fun saveWebStage(
    token: String, name: String, mime: String, history: ExportedFileHistory, current: () -> Boolean,
) {
    val path = stagedExportPath(token)
    var saved = false
    var recorded = false
    try {
        val size = withContext(Dispatchers.Default) { webFileSize(path) }
        if (!current()) return
        val uri = Host.call("exportFile", token, name)
        if (uri.isEmpty() || !current()) return
        saved = true
        history.record(DownloadedFile(
            name, mime, uri, Clock.System.now().toEpochMilliseconds(),
            DownloadedFile.CATEGORY_OTHER, size,
        ), current)
        recorded = true
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        // A failed history update cannot undo a completed system copy.
    } finally {
        unlink(path)
    }
    if (current()) showBriefMessage(browserDownloadResult(name.takeIf { saved }, recorded))
}
