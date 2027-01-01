package com.xjtu.toolbox.harmony

/**
 * Pure KMP policy and lifecycle guards for the isolated HarmonyOS JSVM sandbox.
 *
 * Kept free of OHOS cinterop types so JVM unit tests can verify heap limits,
 * timeout enforcement, dynamic code-generation lockdown, and disposal ordering.
 */
internal object HarmonyJsvmPolicy {
    /** Hard cap on V8 old-generation heap inside a plugin VM (32 MiB). */
    const val DEFAULT_MAX_OLD_GEN_BYTES: Long = 32L * 1024L * 1024L

    /** Hard cap on V8 young-generation heap inside a plugin VM (4 MiB). */
    const val DEFAULT_MAX_YOUNG_GEN_BYTES: Long = 4L * 1024L * 1024L

    /** Initial old-generation reservation (2 MiB). */
    const val DEFAULT_INIT_OLD_GEN_BYTES: Long = 2L * 1024L * 1024L

    /** Initial young-generation reservation (512 KiB). */
    const val DEFAULT_INIT_YOUNG_GEN_BYTES: Long = 512L * 1024L

    /** Maximum allowed heap size configured by any caller (64 MiB). */
    const val HARD_MAX_HEAP_BYTES: Long = 64L * 1024L * 1024L

    /** Trigger GC memory pressure notification once usage reaches 80% of cap. */
    const val MEMORY_PRESSURE_RATIO: Double = 0.80

    /** Default single-call script execution budget (200 ms). */
    const val DEFAULT_TIMEOUT_MS: Long = 200L

    /** Maximum allowed script execution budget (5,000 ms). */
    const val MAX_TIMEOUT_MS: Long = 5_000L

    /** Maximum UTF-8 script source payload accepted per evaluation (256 KiB). */
    const val MAX_SCRIPT_BYTES: Int = 256 * 1024

    /** Maximum UTF-8 result buffer copied back from JSVM (64 KiB). */
    const val MAX_RESULT_BYTES: Int = 64 * 1024

    /**
     * Exact JS lockdown bootstrap executed immediately after creating each JSVM_Env
     * and before any untrusted script runs.
     *
     * Disables eval, Function, AsyncFunction, GeneratorFunction, AsyncGeneratorFunction,
     * and WebAssembly so dynamic code generation is blocked inside the isolate.
     */
    const val LOCKDOWN_BOOTSTRAP_JS: String = """(function () {
  'use strict';
  var blocked = function () {
    throw new TypeError('Dynamic code generation is disabled in sandbox');
  };
  var lock = function (target, key, value) {
    try {
      Object.defineProperty(target, key, {
        value: value,
        writable: false,
        configurable: false,
        enumerable: false
      });
    } catch (_) {}
  };
  var constructors = [
    function () {},
    (function* () {}),
    async function () {},
    (async function* () {})
  ];
  for (var i = 0; i < constructors.length; i++) {
    var ctor = constructors[i] && constructors[i].constructor;
    if (ctor && ctor.prototype) {
      lock(ctor.prototype, 'constructor', blocked);
      try { Object.freeze(ctor.prototype); } catch (_) {}
    }
    if (ctor) {
      try { Object.freeze(ctor); } catch (_) {}
    }
  }
  lock(globalThis, 'eval', blocked);
  lock(globalThis, 'Function', blocked);
  lock(globalThis, 'WebAssembly', undefined);
})();"""

    /** Pattern matching forbidden dynamic code generation primitives in policy audits. */
    val LOCKED_GLOBALS: Set<String> = setOf("eval", "Function", "WebAssembly")

    data class Limits(
        val maxOldGenerationBytes: Long = DEFAULT_MAX_OLD_GEN_BYTES,
        val maxYoungGenerationBytes: Long = DEFAULT_MAX_YOUNG_GEN_BYTES,
        val initialOldGenerationBytes: Long = DEFAULT_INIT_OLD_GEN_BYTES,
        val initialYoungGenerationBytes: Long = DEFAULT_INIT_YOUNG_GEN_BYTES,
        val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        val maxScriptBytes: Int = MAX_SCRIPT_BYTES,
    ) {
        init {
            require(maxOldGenerationBytes in 1..HARD_MAX_HEAP_BYTES) {
                "maxOldGenerationBytes out of range: $maxOldGenerationBytes"
            }
            require(maxYoungGenerationBytes in 1..maxOldGenerationBytes) {
                "maxYoungGenerationBytes out of range: $maxYoungGenerationBytes"
            }
            require(initialOldGenerationBytes in 0..maxOldGenerationBytes) {
                "initialOldGenerationBytes out of range: $initialOldGenerationBytes"
            }
            require(initialYoungGenerationBytes in 0..maxYoungGenerationBytes) {
                "initialYoungGenerationBytes out of range: $initialYoungGenerationBytes"
            }
            require(timeoutMs in 1..MAX_TIMEOUT_MS) {
                "timeoutMs out of range: $timeoutMs"
            }
            require(maxScriptBytes in 1..MAX_SCRIPT_BYTES) {
                "maxScriptBytes out of range: $maxScriptBytes"
            }
        }

        val totalHeapCapBytes: Long
            get() = maxOldGenerationBytes + maxYoungGenerationBytes
    }

    data class HeapSnapshot(
        val usedHeapBytes: Long,
        val totalHeapBytes: Long,
        val heapSizeLimitBytes: Long,
        val externalMemoryBytes: Long,
    ) {
        val totalAccountedBytes: Long
            get() = (usedHeapBytes.coerceAtLeast(0L)) + (externalMemoryBytes.coerceAtLeast(0L))
    }

    enum class MemoryVerdict {
        OK,
        PRESSURE,
        LIMIT_EXCEEDED,
    }

    enum class EvalVerdict {
        OK,
        ENGINE_DISPOSED,
        SCRIPT_EMPTY,
        SCRIPT_TOO_LARGE,
        DEADLINE_EXCEEDED,
        HEAP_EXCEEDED,
        EXECUTION_ERROR,
    }

    /** Classifies heap usage against [limits]. */
    fun checkMemory(snapshot: HeapSnapshot, limits: Limits): MemoryVerdict {
        val cap = limits.totalHeapCapBytes
        val used = snapshot.totalAccountedBytes
        if (used >= cap) return MemoryVerdict.LIMIT_EXCEEDED
        if (snapshot.heapSizeLimitBytes in 1..cap && used >= snapshot.heapSizeLimitBytes) {
            return MemoryVerdict.LIMIT_EXCEEDED
        }
        val threshold = (cap * MEMORY_PRESSURE_RATIO).toLong()
        return if (used >= threshold) MemoryVerdict.PRESSURE else MemoryVerdict.OK
    }

    /** Returns true when [nowMs] has reached or exceeded [deadlineMs]. */
    fun isTimedOut(startMs: Long, nowMs: Long, timeoutMs: Long): Boolean {
        val elapsed = nowMs - startMs
        return elapsed < 0L || elapsed >= timeoutMs
    }

    /** Validates pre-execution script bounds and engine liveness. */
    fun validateScript(source: String, disposed: Boolean, limits: Limits): EvalVerdict {
        if (disposed) return EvalVerdict.ENGINE_DISPOSED
        if (source.isEmpty()) return EvalVerdict.SCRIPT_EMPTY
        if (source.encodeToByteArray().size > limits.maxScriptBytes) return EvalVerdict.SCRIPT_TOO_LARGE
        return EvalVerdict.OK
    }

    /**
     * Tracks deterministic disposal order for JSVM resources:
     * envScope -> env -> vmScope -> vm.
     */
    class LifecycleTracker {
        private val closedSteps = mutableListOf<String>()
        var disposed: Boolean = false
            private set

        val steps: List<String> get() = closedSteps.toList()

        fun disposeOnce(
            closeEnvScope: () -> Unit,
            destroyEnv: () -> Unit,
            closeVmScope: () -> Unit,
            destroyVm: () -> Unit,
        ) {
            if (disposed) return
            disposed = true
            try {
                closeEnvScope()
                closedSteps += "closeEnvScope"
            } finally {
                try {
                    destroyEnv()
                    closedSteps += "destroyEnv"
                } finally {
                    try {
                        closeVmScope()
                        closedSteps += "closeVmScope"
                    } finally {
                        destroyVm()
                        closedSteps += "destroyVm"
                    }
                }
            }
        }
    }
}
