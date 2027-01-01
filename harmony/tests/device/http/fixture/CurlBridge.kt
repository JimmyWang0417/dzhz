@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package com.xjtu.toolbox.benchmark

import kotlinx.cinterop.*
import kotlinx.coroutines.runBlocking
import kotlin.native.CName
import platform.posix.memcpy

@CName("bench_open")
fun benchOpen(origin: CPointer<ByteVar>, caPath: CPointer<ByteVar>): COpaquePointer? = try {
    StableRef.create(CurlBench(origin.toKString(), caPath.toKString())).asCPointer()
} catch (_: Exception) {
    null
}

@CName("bench_fetch")
fun benchFetch(
    session: COpaquePointer,
    fresh: Int,
    size: Int,
    buffer: CPointer<ByteVar>,
    status: CPointer<IntVar>,
    connection: CPointer<LongVar>,
    request: CPointer<LongVar>,
): Int = try {
    val client = session.asStableRef<CurlBench>().get()
    val reply = runBlocking { client.fetch(if (fresh != 0) "fresh" else "reuse", size) }
    status.pointed.value = reply.status
    connection.pointed.value = wireId(reply.connection)
    request.pointed.value = wireId(reply.request)
    if (reply.body.size <= size && reply.body.isNotEmpty()) {
        reply.body.usePinned { memcpy(buffer, it.addressOf(0), reply.body.size.convert()) }
    }
    reply.body.size
} catch (_: Exception) {
    -1
}

private fun wireId(value: String?): Long {
    val parsed = value?.toLongOrNull() ?: return 0
    return if (parsed > 0 && parsed.toString() == value) parsed else 0
}

@CName("bench_close")
fun benchClose(session: COpaquePointer): Int {
    val ref = session.asStableRef<CurlBench>()
    return try {
        ref.get().close()
        0
    } catch (_: Exception) {
        -1
    } finally {
        ref.dispose()
    }
}
