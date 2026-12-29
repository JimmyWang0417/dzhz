package com.xjtu.toolbox.desktop.archive

import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.RowsUndo
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.remote.AutoSyncState
import com.xjtu.toolbox.archive.remote.WebDavSyncStore
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.StoreWriteGate
import com.xjtu.toolbox.platform.keyValueStoreWriteObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** 仅在当前线程执行同步本地落盘写操作时抑制写观察者，避免屏蔽并发的用户编辑。 */
internal object SyncWriteSuppression {
    private val depth = ThreadLocal.withInitial { 0 }

    fun isSuppressed(): Boolean = depth.get() > 0

    inline fun <T> withSuppressed(block: () -> T): T {
        depth.set(depth.get() + 1)
        try {
            return block()
        } finally {
            val next = depth.get() - 1
            if (next <= 0) depth.remove() else depth.set(next)
        }
    }
}

/** 仅包裹同步写侧的同步方法，不跨越挂起点或远端 I/O。 */
internal class SyncSuppressedArchiveImportTarget(
    private val delegate: ArchiveImportTarget,
) : ArchiveImportTarget by delegate {
    override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) =
        SyncWriteSuppression.withSuppressed { delegate.putKey(rawName, key, value, at) }

    override fun putFile(suffix: String, relPath: String, content: String) =
        SyncWriteSuppression.withSuppressed { delegate.putFile(suffix, relPath, content) }

    override fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) =
        SyncWriteSuppression.withSuppressed { delegate.putBinaryFile(suffix, relPath, bytes) }

    override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean =
        SyncWriteSuppression.withSuppressed { delegate.applyRowFile(suffix, relPath, content) }

    override fun deleteRowFile(suffix: String, relPath: String): Boolean =
        SyncWriteSuppression.withSuppressed { delegate.deleteRowFile(suffix, relPath) }

    override fun removeKey(rawName: String, key: String): Boolean =
        SyncWriteSuppression.withSuppressed { delegate.removeKey(rawName, key) }

    override fun removeFile(suffix: String, relPath: String): Boolean =
        SyncWriteSuppression.withSuppressed { delegate.removeFile(suffix, relPath) }

    override fun writeRows(relPath: String, add: List<JsonObject>, replace: List<JsonObject>): RowsUndo =
        SyncWriteSuppression.withSuppressed { delegate.writeRows(relPath, add, replace) }

    override fun undoRows(relPath: String, undo: RowsUndo): Boolean =
        SyncWriteSuppression.withSuppressed { delegate.undoRows(relPath, undo) }
}

/**
 * 桌面端进程内 WebDAV 自动同步服务：
 * 仅在持有数据根写锁（[StoreWriteGate.allowsWrites]）、开关已开启且未因鉴权失败暂停时运行；
 * 提供启动拉取、按周期轮询、30s 脏标记防抖及退出时 3s 有界补刷。
 */
internal class DesktopAutoSyncService(
    private val scope: CoroutineScope,
    private val syncStore: WebDavSyncStore = DesktopArchiveHost.createDesktopSyncStore(),
    private val engine: UnifiedSyncEngine = DesktopArchiveHost.sharedDesktopSyncEngine(syncStore),
    private val allowsWrites: () -> Boolean = { StoreWriteGate.allowsWrites },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val shutdownTimeoutMs: Long = SHUTDOWN_TIMEOUT_MS,
) {
    private val lock = Any()
    private var loopJob: Job? = null
    private var debounceJob: Job? = null
    private var pendingGeneration: Long = 0L
    private var syncedGeneration: Long = 0L
    private var inFlightSyncs: Int = 0
    private var stopped: Boolean = false
    private val writeObserver: (String) -> Unit = { _ ->
        if (!SyncWriteSuppression.isSuppressed()) markDirty()
    }

    fun start() {
        synchronized(lock) {
            stopped = false
            active = this
            keyValueStoreWriteObserver = writeObserver
        }
        refresh(runStartupPull = true)
    }

    fun refresh(runStartupPull: Boolean = false) {
        synchronized(lock) {
            if (stopped) return
            loopJob?.cancel()
            loopJob = null
            val state = syncStore.loadAutoSyncState()
            if (!canRun(state) || state.options.intervalMinutes <= 0) {
                debounceJob?.cancel()
                debounceJob = null
                return
            }
            val intervalMs = effectiveIntervalMinutes(state.options.intervalMinutes) * 60_000L
            loopJob = scope.launch(Dispatchers.IO) {
                if (runStartupPull) {
                    val outcome = runSync(SyncTrigger.AUTO_APP_START)
                    if (outcome is SyncOutcome.PausedAuthError) return@launch
                }
                while (isActive) {
                    delay(intervalMs)
                    if (!canRun()) return@launch
                    val outcome = runSync(SyncTrigger.AUTO_BACKGROUND)
                    if (outcome is SyncOutcome.PausedAuthError) return@launch
                }
            }
        }
    }

    fun markDirty() {
        synchronized(lock) {
            if (stopped || !canRun()) {
                syncedGeneration = pendingGeneration
                return
            }
            pendingGeneration++
            // 同步已在途时不取消当前任务；保留更高代数，待其在 finally 中补排防抖同步。
            if (inFlightSyncs == 0) {
                scheduleDebounceLocked()
            }
        }
    }

    suspend fun flushOnShutdown() {
        val shouldFlush = synchronized(lock) {
            val need = pendingGeneration > syncedGeneration && canRun()
            debounceJob?.cancel()
            debounceJob = null
            loopJob?.cancel()
            loopJob = null
            need
        }
        if (!shouldFlush) return
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(shutdownTimeoutMs) {
                runSync(SyncTrigger.AUTO_CHANGE_DEBOUNCE)
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            stopped = true
            if (active === this) {
                active = null
                if (keyValueStoreWriteObserver === writeObserver) {
                    keyValueStoreWriteObserver = null
                }
            }
            syncedGeneration = pendingGeneration
            debounceJob?.cancel()
            debounceJob = null
            loopJob?.cancel()
            loopJob = null
        }
    }

    internal fun canRun(state: AutoSyncState = syncStore.loadAutoSyncState()): Boolean =
        allowsWrites() && syncStore.isConfigured() && state.options.enabled && !state.pausedAuth

    private fun scheduleDebounceLocked() {
        debounceJob?.cancel()
        debounceJob = scope.launch(Dispatchers.IO) {
            delay(debounceMs)
            runSync(SyncTrigger.AUTO_CHANGE_DEBOUNCE, owningDebounceJob = coroutineContext[Job])
        }
    }

    private suspend fun runSync(trigger: SyncTrigger, owningDebounceJob: Job? = null): SyncOutcome? {
        val targetGeneration = synchronized(lock) {
            if (!canRun()) {
                if (owningDebounceJob != null && debounceJob === owningDebounceJob) {
                    debounceJob = null
                }
                return null
            }
            inFlightSyncs++
            pendingGeneration
        }
        var succeeded = false
        var pausedAuth = false
        var cancelled = false
        return try {
            val outcome = engine.syncNow(trigger)
            if (allowsWrites()) {
                syncStore.recordAutoSyncOutcome(outcome, nowMs())
            }
            succeeded = outcome is SyncOutcome.Synced || outcome is SyncOutcome.UpToDate
            pausedAuth = outcome is SyncOutcome.PausedAuthError
            if (pausedAuth) {
                cancelJobs()
            }
            outcome
        } catch (e: CancellationException) {
            cancelled = true
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "桌面自动同步失败：${e.message}") // l10n-ignore
            null
        } finally {
            synchronized(lock) {
                if (owningDebounceJob != null && debounceJob === owningDebounceJob) {
                    debounceJob = null
                }
                inFlightSyncs = (inFlightSyncs - 1).coerceAtLeast(0)
                if (succeeded && targetGeneration > syncedGeneration) {
                    syncedGeneration = targetGeneration
                }
                if (!stopped &&
                    !cancelled &&
                    !pausedAuth &&
                    succeeded &&
                    inFlightSyncs == 0 &&
                    pendingGeneration > syncedGeneration &&
                    debounceJob == null &&
                    canRun()
                ) {
                    scheduleDebounceLocked()
                }
            }
        }
    }

    private fun cancelJobs() {
        synchronized(lock) {
            debounceJob?.cancel()
            debounceJob = null
            loopJob?.cancel()
            loopJob = null
        }
    }

    companion object {
        private const val TAG = "DesktopAutoSync"
        const val DEFAULT_INTERVAL_MINUTES = 120
        const val MIN_INTERVAL_MINUTES = 30
        const val DEFAULT_DEBOUNCE_MS = 30_000L
        const val SHUTDOWN_TIMEOUT_MS = 3_000L

        @Volatile
        private var active: DesktopAutoSyncService? = null

        fun effectiveIntervalMinutes(intervalMinutes: Int): Int =
            intervalMinutes.coerceAtLeast(MIN_INTERVAL_MINUTES)

        fun refreshActive() {
            active?.refresh(runStartupPull = false)
        }

        fun markDirtyActive() {
            active?.markDirty()
        }
    }
}
