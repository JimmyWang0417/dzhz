@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.dzpz.TranscriptSaveSink
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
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
) : TranscriptSaveSink {
    override val actionLabel = "另存为"
    override val hint = "在系统文件选择器中选择保存位置，可用文件管理器或 PDF 阅读器打开。"
    override val locationLabel = "所选位置"

    private var saving = false

    private fun isCurrent() = scope.isActive && accountId != null &&
        AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == accountId

    override fun save(filename: String, bytes: ByteArray) {
        if (saving || !isCurrent()) return
        saving = true
        scope.action {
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
                if (!isCurrent()) return@action
                val uri = Host.call("exportFile", token, filename)
                if (uri.isNotEmpty() && isCurrent()) Host.notify("已保存到所选位置")
            } finally {
                if (ownsStage) unlink(path)
                saving = false
            }
        }
    }
}
