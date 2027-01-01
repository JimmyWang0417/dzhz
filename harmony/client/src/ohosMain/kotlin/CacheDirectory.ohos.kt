@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import kotlinx.cinterop.*
import kotlinx.coroutines.CompletableDeferred
import platform.posix.stat

private val cacheRoot = CompletableDeferred<String>()

internal suspend fun appCacheDirectory(): String =
    if (cacheRoot.isCompleted) cacheRoot.await()
    else Host.call("cacheDirectory", "").also { path ->
        require(path.startsWith('/') && path.length > 1)
        cacheRoot.complete(path)
    }

internal fun lastModifiedMillis(path: String): Long = memScoped {
    val info = alloc<stat>()
    if (stat(path, info.ptr) == 0) info.st_mtim.tv_sec * 1000L + info.st_mtim.tv_nsec / 1_000_000L else 0L
}
