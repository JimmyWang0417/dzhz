@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.harmony.jsvm.*
import kotlinx.cinterop.*
import kotlinx.coroutines.CancellationException
import platform.posix.size_tVar
import kotlin.time.TimeSource

/**
 * Result of running a single script evaluation inside [HarmonyJsvmEngine].
 */
internal data class HarmonyJsvmResult(
    val verdict: HarmonyJsvmPolicy.EvalVerdict,
    val value: String = "",
    val statusCode: Int = 0,
    val heap: HarmonyJsvmPolicy.HeapSnapshot? = null,
)

/**
 * Optional future native termination hook.
 *
 * DevEco SDK 6.1.1.125 (API 24) does not declare `OH_JSVM_TerminateExecution` in
 * `ark_runtime/jsvm.h` or export it from `libjsvm.so`. Callers may inject a hook
 * when targeting a future runtime that exposes hard preemption.
 */
internal fun interface HarmonyJsvmTerminator {
    fun requestTermination()
}

/**
 * Official HarmonyOS JSVM sandbox engine foundation.
 *
 * Keeps `PluginHost.ohos.kt` at `supportedApi = 0` until JS plugin APIs land;
 * this class provides the isolated VM/env lifecycle, weak-linked API 12+ heap
 * statistics, API 18+ OOM/fatal handlers, memory-pressure notifications,
 * eval/Function/WebAssembly lockdown bootstrap, and deterministic disposal.
 */
internal class HarmonyJsvmEngine(
    val limits: HarmonyJsvmPolicy.Limits = HarmonyJsvmPolicy.Limits(),
    private val terminator: HarmonyJsvmTerminator? = null,
) {
    private val lock = Any()
    private val lifecycle = HarmonyJsvmPolicy.LifecycleTracker()
    private var vm: COpaquePointer? = null
    private var vmScope: COpaquePointer? = null
    private var env: COpaquePointer? = null
    private var envScope: COpaquePointer? = null
    private var initialized: Boolean = false

    val isDisposed: Boolean get() = lifecycle.disposed
    val hasHeapStatistics: Boolean get() = dzhz_jsvm_has_heap_stats() != 0
    val hasErrorHandlers: Boolean get() = dzhz_jsvm_has_error_handlers() != 0
    val oomCount: Int get() = dzhz_jsvm_oom_count()
    val fatalCount: Int get() = dzhz_jsvm_fatal_count()

    private fun ensureOpenLocked() {
        check(!lifecycle.disposed) { "HarmonyJsvmEngine is already disposed" }
        if (initialized) return
        val initStatus = dzhz_jsvm_init_once()
        check(dzhz_jsvm_is_ok(initStatus) != 0) { "OH_JSVM_Init failed ($initStatus)" }

        memScoped {
            val vmOut = alloc<COpaquePointerVar>()
            val createStatus = dzhz_jsvm_create_vm(
                limits.maxOldGenerationBytes.toULong(),
                limits.maxYoungGenerationBytes.toULong(),
                limits.initialOldGenerationBytes.toULong(),
                limits.initialYoungGenerationBytes.toULong(),
                vmOut.ptr,
            )
            check(dzhz_jsvm_is_ok(createStatus) != 0 && vmOut.value != null) {
                "OH_JSVM_CreateVM failed ($createStatus)"
            }
            val createdVm = vmOut.value!!
            vm = createdVm

            val vmScopeOut = alloc<COpaquePointerVar>()
            val vmScopeStatus = dzhz_jsvm_open_vm_scope(createdVm, vmScopeOut.ptr)
            if (dzhz_jsvm_is_ok(vmScopeStatus) == 0 || vmScopeOut.value == null) {
                disposeLocked()
                error("OH_JSVM_OpenVMScope failed ($vmScopeStatus)")
            }
            vmScope = vmScopeOut.value

            val envOut = alloc<COpaquePointerVar>()
            val envStatus = dzhz_jsvm_create_env(createdVm, envOut.ptr)
            if (dzhz_jsvm_is_ok(envStatus) == 0 || envOut.value == null) {
                disposeLocked()
                error("OH_JSVM_CreateEnv failed ($envStatus)")
            }
            val createdEnv = envOut.value!!
            env = createdEnv

            val envScopeOut = alloc<COpaquePointerVar>()
            val envScopeStatus = dzhz_jsvm_open_env_scope(createdEnv, envScopeOut.ptr)
            if (dzhz_jsvm_is_ok(envScopeStatus) == 0 || envScopeOut.value == null) {
                disposeLocked()
                error("OH_JSVM_OpenEnvScope failed ($envScopeStatus)")
            }
            envScope = envScopeOut.value

            val lockdown = evalRawLocked(createdEnv, HarmonyJsvmPolicy.LOCKDOWN_BOOTSTRAP_JS)
            if (lockdown.verdict != HarmonyJsvmPolicy.EvalVerdict.OK) {
                disposeLocked()
                error("JSVM lockdown bootstrap failed (${lockdown.statusCode})")
            }
            initialized = true
        }
    }

    /** Evaluates UTF-8 JavaScript inside the locked-down VM with memory and deadline checks. */
    fun evaluate(source: String): HarmonyJsvmResult =
        com.xjtu.toolbox.platform.synchronizedBlock(lock) {
            val preflight = HarmonyJsvmPolicy.validateScript(source, lifecycle.disposed, limits)
            if (preflight != HarmonyJsvmPolicy.EvalVerdict.OK) {
                return@synchronizedBlock HarmonyJsvmResult(verdict = preflight)
            }
            try {
                ensureOpenLocked()
                val activeEnv = checkNotNull(env)
                val beforeHeap = readHeapLocked()
                if (beforeHeap != null) {
                    when (HarmonyJsvmPolicy.checkMemory(beforeHeap, limits)) {
                        HarmonyJsvmPolicy.MemoryVerdict.LIMIT_EXCEEDED -> {
                            dzhz_jsvm_notify_pressure(activeEnv, 1)
                            return@synchronizedBlock HarmonyJsvmResult(
                                verdict = HarmonyJsvmPolicy.EvalVerdict.HEAP_EXCEEDED,
                                heap = beforeHeap,
                            )
                        }
                        HarmonyJsvmPolicy.MemoryVerdict.PRESSURE -> {
                            dzhz_jsvm_notify_pressure(activeEnv, 0)
                        }
                        HarmonyJsvmPolicy.MemoryVerdict.OK -> Unit
                    }
                }

                val mark = TimeSource.Monotonic.markNow()
                val outcome = evalRawLocked(activeEnv, source)
                val elapsedMs = mark.elapsedNow().inWholeMilliseconds
                val afterHeap = readHeapLocked()

                if (afterHeap != null) {
                    when (HarmonyJsvmPolicy.checkMemory(afterHeap, limits)) {
                        HarmonyJsvmPolicy.MemoryVerdict.LIMIT_EXCEEDED -> {
                            dzhz_jsvm_notify_pressure(activeEnv, 1)
                            return@synchronizedBlock HarmonyJsvmResult(
                                verdict = HarmonyJsvmPolicy.EvalVerdict.HEAP_EXCEEDED,
                                statusCode = outcome.statusCode,
                                heap = afterHeap,
                            )
                        }
                        HarmonyJsvmPolicy.MemoryVerdict.PRESSURE -> {
                            dzhz_jsvm_notify_pressure(activeEnv, 0)
                        }
                        HarmonyJsvmPolicy.MemoryVerdict.OK -> Unit
                    }
                }

                if (HarmonyJsvmPolicy.isTimedOut(0L, elapsedMs, limits.timeoutMs)) {
                    terminator?.requestTermination()
                    return@synchronizedBlock HarmonyJsvmResult(
                        verdict = HarmonyJsvmPolicy.EvalVerdict.DEADLINE_EXCEEDED,
                        statusCode = outcome.statusCode,
                        heap = afterHeap,
                    )
                }

                outcome.copy(heap = afterHeap)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                HarmonyJsvmResult(
                    verdict = HarmonyJsvmPolicy.EvalVerdict.EXECUTION_ERROR,
                    value = t.message.orEmpty(),
                    statusCode = -1,
                )
            }
        }

    /** Returns current heap statistics when API 12+ `OH_JSVM_GetHeapStatistics` is available. */
    fun heapStatistics(): HarmonyJsvmPolicy.HeapSnapshot? =
        com.xjtu.toolbox.platform.synchronizedBlock(lock) {
            if (lifecycle.disposed) return@synchronizedBlock null
            readHeapLocked()
        }

    /** Signals external execution termination hook when present. */
    fun terminateExecution() {
        terminator?.requestTermination()
    }

    /** Deterministically releases envScope -> env -> vmScope -> vm exactly once. */
    fun dispose() = com.xjtu.toolbox.platform.synchronizedBlock(lock) {
        disposeLocked()
    }

    private fun disposeLocked() {
        val currentEnvScope = envScope
        val currentEnv = env
        val currentVmScope = vmScope
        val currentVm = vm
        envScope = null
        env = null
        vmScope = null
        vm = null
        initialized = false

        lifecycle.disposeOnce(
            closeEnvScope = {
                if (currentEnv != null && currentEnvScope != null) {
                    dzhz_jsvm_close_env_scope(currentEnv, currentEnvScope)
                }
            },
            destroyEnv = {
                if (currentEnv != null) {
                    dzhz_jsvm_destroy_env(currentEnv)
                }
            },
            closeVmScope = {
                if (currentVm != null && currentVmScope != null) {
                    dzhz_jsvm_close_vm_scope(currentVm, currentVmScope)
                }
            },
            destroyVm = {
                if (currentVm != null) {
                    dzhz_jsvm_destroy_vm(currentVm)
                }
            },
        )
    }

    private fun readHeapLocked(): HarmonyJsvmPolicy.HeapSnapshot? {
        val activeVm = vm ?: return null
        return memScoped {
            val used = alloc<size_tVar>()
            val total = alloc<size_tVar>()
            val limit = alloc<size_tVar>()
            val external = alloc<size_tVar>()
            val status = dzhz_jsvm_get_heap_stats(activeVm, used.ptr, total.ptr, limit.ptr, external.ptr)
            if (dzhz_jsvm_is_ok(status) == 0) return@memScoped null
            HarmonyJsvmPolicy.HeapSnapshot(
                usedHeapBytes = used.value.toLong(),
                totalHeapBytes = total.value.toLong(),
                heapSizeLimitBytes = limit.value.toLong(),
                externalMemoryBytes = external.value.toLong(),
            )
        }
    }

    private fun evalRawLocked(activeEnv: COpaquePointer, source: String): HarmonyJsvmResult {
        val srcBytes = source.encodeToByteArray()
        return memScoped {
            val outBuf = allocArray<ByteVar>(HarmonyJsvmPolicy.MAX_RESULT_BYTES)
            val outLen = alloc<size_tVar>()
            val status = srcBytes.usePinned { pinned ->
                val ptr = if (srcBytes.isEmpty()) "".cstr.getPointer(this) else pinned.addressOf(0)
                dzhz_jsvm_eval_utf8(
                    activeEnv,
                    ptr,
                    srcBytes.size.toULong(),
                    outBuf,
                    HarmonyJsvmPolicy.MAX_RESULT_BYTES.toULong(),
                    outLen.ptr,
                )
            }
            val length = outLen.value.toInt().coerceIn(0, HarmonyJsvmPolicy.MAX_RESULT_BYTES)
            val text = if (length == 0) "" else outBuf.readBytes(length).decodeToString()
            val verdict = if (dzhz_jsvm_is_ok(status) != 0) {
                HarmonyJsvmPolicy.EvalVerdict.OK
            } else {
                HarmonyJsvmPolicy.EvalVerdict.EXECUTION_ERROR
            }
            HarmonyJsvmResult(verdict = verdict, value = text, statusCode = status)
        }
    }
}
