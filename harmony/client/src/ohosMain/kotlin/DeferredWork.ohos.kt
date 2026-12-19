@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import com.xjtu.toolbox.platform.DeferredTask
import kotlinx.serialization.json.*
import platform.posix.memcpy

internal fun encodeDeferredTasks(tasks: List<DeferredTask>): String = buildJsonArray {
    tasks.forEach { task ->
        addJsonObject {
            put("id", task.id)
            put("interval", task.intervalMs)
            put("enabled", task.enabled)
        }
    }
}.toString()

private class Run(val id: Int, val owner: Job = Job())
private val runs = MutableStateFlow<Map<Int, Run>>(emptyMap())

@CName("DzhzPrepareDeferred")
fun prepareDeferred(token: Int, id: Int, directory: CPointer<ByteVar>?, database: CPointer<ByteVar>?): Int {
    if (token <= 0 || directory == null || id !in deferredHandlers) return 0
    val path = directory.toKString()
    if (!path.startsWith('/')) return 0
    // Called only in the scheduler extension's separate process, before any store is opened.
    Host.databaseDirectory = database?.toKString()?.takeIf { it.startsWith('/') } ?: return 0
    Host.directory = path
    val before = runs.value
    if (token in before || before.values.any { it.id == id }) return 0
    return if (runs.compareAndSet(before, before + (token to Run(id)))) 1 else 0
}

@CName("DzhzCancelDeferred")
fun cancelDeferred(token: Int) {
    runs.value[token]?.owner?.cancel()
    runs.update { it - token }
}

@CName("DzhzRunDeferred")
fun runDeferred(token: Int, out: CPointer<ByteVar>?, capacity: Int): Int {
    val run = runs.value[token] ?: return 0
    if (out == null || capacity <= 0) return 0
    return try {
        val bytes = runBlocking(Dispatchers.Default + run.owner) {
            withTimeout(100_000L) { deferredHandlers.getValue(run.id).invoke(run.id) }
        }.encodeToByteArray()
        if (bytes.isEmpty() || bytes.size > capacity || !run.owner.isActive) return 0
        bytes.usePinned { memcpy(out, it.addressOf(0), bytes.size.convert()) }
        bytes.size
    } catch (_: Throwable) {
        // No account, document, or server error can cross the native ABI.
        0
    }
}
