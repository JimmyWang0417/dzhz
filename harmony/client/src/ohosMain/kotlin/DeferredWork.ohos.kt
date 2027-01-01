@file:OptIn(kotlin.experimental.ExperimentalNativeApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import com.xjtu.toolbox.platform.DeferredTask
import kotlinx.serialization.json.*
import platform.posix.memcpy

// WorkInfo.repeatCycleTime has a two-hour floor. earliestStartTime only controls the first run.
internal const val MIN_PERIODIC_WORK_MS = 2 * 60 * 60 * 1000L

internal fun encodeDeferredTasks(tasks: List<DeferredTask>): String = buildJsonArray {
    tasks.forEach { task ->
        addJsonObject {
            put("id", task.id)
            put("interval", task.intervalFor(MIN_PERIODIC_WORK_MS))
            put("enabled", task.enabled)
        }
    }
}.toString()

private class Run(val id: Int, val owner: Job = Job()) {
    val receipt = MutableStateFlow<((Int, Boolean?) -> Boolean)?>(null)
}

internal class DeferredReceipt(
    val attach: ((Int, Boolean?) -> Boolean) -> Unit,
) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<DeferredReceipt>
}

@CName("DzhzDeferredResult")
fun deferredResult(token: Int, index: Int, outcome: Int): Int = try {
    val run = runs.value[token]
    val success = if (outcome == 0) null else outcome == 1
    if (run != null && run.owner.isActive && run.receipt.value?.invoke(index, success) == true) 1 else 0
} catch (_: Throwable) {
    0
}

private val runs = MutableStateFlow<Map<Int, Run>>(emptyMap())

@CName("DzhzPrepareDeferred")
fun prepareDeferred(token: Int, id: Int, directory: CPointer<ByteVar>?, database: CPointer<ByteVar>?): Int = atNativeBoundary(0) {
    if (token <= 0 || directory == null || id !in deferredHandlers) return@atNativeBoundary 0
    val path = directory.toKString()
    if (!path.startsWith('/')) return@atNativeBoundary 0
    val db = database?.toKString()?.takeIf { it.startsWith('/') } ?: return@atNativeBoundary 0
    val before = runs.value
    if (token in before || before.values.any { it.id == id }) return@atNativeBoundary 0
    // Called only in the scheduler extension's separate process, before any store is opened.
    com.xjtu.toolbox.platform.usesCollectionRows = true
    Host.databaseDirectory = db
    Host.directory = path
    if (runs.compareAndSet(before, before + (token to Run(id)))) 1 else 0
}

@CName("DzhzCancelDeferred")
fun cancelDeferred(token: Int) = atNativeBoundary(Unit) {
    try {
        runs.value[token]?.owner?.cancel()
    } finally {
        runs.update { it - token }
    }
}

@CName("DzhzRunDeferred")
fun runDeferred(token: Int, out: CPointer<ByteVar>?, capacity: Int): Int {
    if (out == null || capacity <= 0) return 0
    return try {
        val run = runs.value[token] ?: return 0
        val bytes = runBlocking(Dispatchers.Default + run.owner + DeferredReceipt { run.receipt.value = it }) {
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
