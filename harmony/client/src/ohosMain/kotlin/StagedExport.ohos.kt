@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fsync
import platform.posix.fwrite
import platform.posix.rename
import platform.posix.unlink
import kotlin.uuid.Uuid

internal fun stagedExportPath(token: String) = "${Host.directory}/export-$token.part"

internal suspend fun <T> withStagedExport(bytes: ByteArray, use: suspend (String) -> T): T {
    require(bytes.isNotEmpty())
    val token = Uuid.random().toString()
    val path = stagedExportPath(token)
    var ownsStage = false
    try {
        withContext(Dispatchers.Default) {
            writeStage(path, bytes) { ownsStage = true }
        }
        currentCoroutineContext().ensureActive()
        return use(token)
    } finally {
        if (ownsStage) unlink(path)
    }
}

/** Replace an app-private file without truncating the last good value if writing fails. */
internal fun replacePrivateFile(path: String, bytes: ByteArray) {
    require(bytes.isNotEmpty())
    val stage = stagedExportPath(Uuid.random().toString())
    var owned = false
    try {
        writeStage(stage, bytes) { owned = true }
        check(rename(stage, path) == 0)
    } finally {
        if (owned) unlink(stage)
    }
}

private fun writeStage(path: String, bytes: ByteArray, opened: () -> Unit) {
    val file = checkNotNull(fopen(path, "wbx"))
    opened()
    try {
        bytes.usePinned {
            check(fwrite(it.addressOf(0), 1uL, bytes.size.toULong(), file) == bytes.size.toULong())
        }
        check(fflush(file) == 0 && fsync(fileno(file)) == 0)
    } finally {
        check(fclose(file) == 0)
    }
}
