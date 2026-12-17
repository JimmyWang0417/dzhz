@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.dzpz.TranscriptSaveSink
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.media.ExportedFileHistory
import kotlin.time.Clock
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fsync
import platform.posix.fwrite
import platform.posix.unlink
import kotlin.uuid.Uuid

/** Hands the downloaded PDF to the existing system save picker. */
internal class HarmonyTranscriptSaver(
    private val epoch: Long,
    private val accountId: String?,
    private val scope: CoroutineScope,
    private val files: ExportedFileHistory,
) : TranscriptSaveSink {
    override val actionLabel = "另存为"
    override val hint = "在系统文件选择器中选择保存位置，可用文件管理器或 PDF 阅读器打开。"
    override val locationLabel = "所选位置"

    private var saving = false

    private fun isCurrent() = scope.isActive && accountId != null && files.accountId == accountId &&
        AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == accountId

    override fun save(filename: String, bytes: ByteArray) {
        if (saving || !isCurrent()) return
        saving = true
        scope.launch {
            val token = Uuid.random().toString()
            val path = "${Host.directory}/export-$token.part"
            var ownsStage = false
            try {
                withContext(Dispatchers.IO) {
                    check(bytes.isNotEmpty())
                    val file = checkNotNull(fopen(path, "wbx"))
                    ownsStage = true
                    try {
                        bytes.usePinned {
                            check(fwrite(it.addressOf(0), 1uL, bytes.size.toULong(), file) == bytes.size.toULong())
                        }
                        check(fflush(file) == 0 && fsync(fileno(file)) == 0)
                    } finally {
                        check(fclose(file) == 0)
                    }
                }
                currentCoroutineContext().ensureActive()
                if (!isCurrent()) return@launch
                val uri = Host.call("exportFile", token, filename)
                currentCoroutineContext().ensureActive()
                if (uri.isEmpty() || !isCurrent()) return@launch
                try {
                    withContext(Dispatchers.IO) {
                        files.record(DownloadedFile(
                            filename, "application/pdf", uri, Clock.System.now().toEpochMilliseconds(),
                            DownloadedFile.CATEGORY_TRANSCRIPT, bytes.size.toLong(),
                        ), ::isCurrent)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    if (isCurrent()) Host.notify("文件已保存，下载记录写入失败")
                    return@launch
                }
                if (isCurrent()) Host.notify("已保存到所选位置")
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (isCurrent()) Host.notify("文件操作未完成")
            } finally {
                if (ownsStage) unlink(path)
                saving = false
            }
        }
    }
}
