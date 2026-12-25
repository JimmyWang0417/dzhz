@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import platform.posix.ENOENT
import platform.posix.O_NOFOLLOW
import platform.posix.O_RDONLY
import platform.posix.SEEK_END
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.close
import platform.posix.errno
import platform.posix.fdopen
import platform.posix.fread
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.lstat
import platform.posix.open
import platform.posix.rewind
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fsync
import platform.posix.fwrite
import platform.posix.rename
import platform.posix.stat
import platform.posix.unlink
import kotlin.uuid.Uuid

internal fun stagedExportPath(token: String) = "${Host.directory}/export-$token.part"

internal suspend fun <T> withStagedExport(bytes: ByteArray, use: suspend (String) -> T): T {
    require(bytes.isNotEmpty())
    return withStagedExport(write = { sink -> sink(bytes) }) { token, _ -> use(token) }
}

internal suspend fun <M, T> withStagedExport(
    write: suspend ((ByteArray) -> Unit) -> M,
    use: suspend (String, M) -> T,
): T {
    val token = Uuid.random().toString()
    val path = stagedExportPath(token)
    var ownsStage = false
    try {
        val metadata = withContext(Dispatchers.Default) {
            val file = checkNotNull(fopen(path, "wbx"))
            ownsStage = true
            var complete = false
            try {
                write { bytes ->
                    if (bytes.isNotEmpty()) {
                        bytes.usePinned {
                            check(fwrite(it.addressOf(0), 1uL, bytes.size.toULong(), file) == bytes.size.toULong())
                        }
                    }
                }.also {
                    check(fflush(file) == 0 && fsync(fileno(file)) == 0)
                    complete = true
                }
            } finally {
                val closed = fclose(file)
                if (complete) check(closed == 0)
            }
        }
        currentCoroutineContext().ensureActive()
        return use(token, metadata)
    } finally {
        if (ownsStage) unlink(path)
    }
}

internal fun readPrivateFile(path: String, maxBytes: Int): ByteArray? {
    val fd = open(path, O_RDONLY or O_NOFOLLOW)
    if (fd < 0) return null
    val file = fdopen(fd, "rb") ?: run { close(fd); return null }
    try {
        if (fseek(file, 0, SEEK_END) != 0) return null
        val size = ftell(file)
        if (size !in 1L..maxBytes.toLong()) return null
        rewind(file)
        val bytes = ByteArray(size.toInt())
        val count = bytes.usePinned { fread(it.addressOf(0), 1uL, size.toULong(), file) }
        return bytes.takeIf { count == size.toULong() }
    } finally {
        fclose(file)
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

internal fun privateFileExists(path: String): Boolean = memScoped {
    val info = alloc<stat>()
    lstat(path, info.ptr) == 0 && (info.st_mode.toUInt() and S_IFMT.toUInt()) == S_IFREG.toUInt()
}

internal fun removePrivateFile(path: String): Boolean = unlink(path) == 0 || errno == ENOENT

