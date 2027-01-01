package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Page-scoped session bound to a single JS plugin generation.
 * Enforces monotonic input sequence fencing, tree size limits, and 16 ms invalidate coalescing.
 */
class PluginJsPageSession internal constructor(
    private val runtime: PluginJsRuntime,
    private val loaded: PluginJsRuntime.LoadedPlugin,
    val sessionId: String,
    val pluginId: String,
    val pageId: String,
    val generation: Long,
    private val onTreeJson: (String) -> Unit,
    private val onFault: (String) -> Unit = {},
) {
    private enum class LifecyclePhase {
        STARTING,
        REPLAYING,
        RUNNING,
    }

    private val lock = Any()
    private val publishLock = Any()
    private val lifecycleMutex = Mutex()
    private var closed = false
    private var lifecyclePhase = LifecyclePhase.STARTING
    private val pendingLifecycleEvents = mutableListOf<String>()
    private var faultNotified = false
    private var latestInputSeq: Long = 0L
    private var runningActionSeq: Long? = null
    private var latestAppliedSeq: Long = 0L
    private var renderEpoch: Long = 0L
    private var lastAppliedRenderEpoch: Long = 0L
    private var lastPublishedSeq: Long = -1L
    private var lastPublishedEpoch: Long = -1L
    private var pendingPublishSeq: Long = -1L
    private var pendingPublishEpoch: Long = -1L
    private var pendingPublishTree: String? = null
    private var publishing = false
    private var pendingInvalidateSeq: Long = -1L
    private var coalesceJob: Job? = null

    suspend fun start() {
        val (initialSeq, startEpoch) = synchronizedBlock(lock) {
            if (closed || runtime.activeGeneration(pluginId) != generation) return@synchronizedBlock null
            latestInputSeq to ++renderEpoch
        } ?: return
        val tree = runtime.runUiOpenAndRender(loaded, pageId, sessionId)
        applyRenderWithEpoch(initialSeq, startEpoch, tree)
        val pending = synchronizedBlock(lock) {
            if (closed || runtime.activeGeneration(pluginId) != generation) {
                pendingLifecycleEvents.clear()
                return@synchronizedBlock null
            }
            if (pendingLifecycleEvents.isEmpty()) {
                lifecyclePhase = LifecyclePhase.RUNNING
                emptyList()
            } else {
                lifecyclePhase = LifecyclePhase.REPLAYING
                pendingLifecycleEvents.toList().also { pendingLifecycleEvents.clear() }
            }
        } ?: return
        if (pending.isNotEmpty()) {
            try {
                replayLifecycleEvents(pending)
            } catch (e: CancellationException) {
                // The only replay worker is going away. Do not leave an open session buffering events.
                destroyAsync()
                throw e
            }
        }
    }

    private suspend fun replayLifecycleEvents(initial: List<String>) {
        lifecycleMutex.withLock {
            var batch = initial
            while (batch.isNotEmpty()) {
                for (event in batch) {
                    val active = synchronizedBlock(lock) {
                        !closed && runtime.activeGeneration(pluginId) == generation
                    }
                    if (!active) return
                    try {
                        runtime.runUiLifecycle(loaded, sessionId, event)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Match live delivery. The runtime counts timeouts and closes a faulted session.
                    }
                }
                batch = synchronizedBlock(lock) {
                    if (closed || runtime.activeGeneration(pluginId) != generation) {
                        pendingLifecycleEvents.clear()
                        emptyList()
                    } else if (pendingLifecycleEvents.isEmpty()) {
                        lifecyclePhase = LifecyclePhase.RUNNING
                        emptyList()
                    } else {
                        pendingLifecycleEvents.toList().also { pendingLifecycleEvents.clear() }
                    }
                }
            }
        }
    }

    suspend fun dispatchAction(actionId: String, value: String?, userGesture: Boolean = true) {
        val (seq, actionEpoch) = synchronizedBlock(lock) {
            if (closed || runtime.activeGeneration(pluginId) != generation) return@synchronizedBlock null
            runningActionSeq = ++latestInputSeq
            latestInputSeq to ++renderEpoch
        } ?: return
        try {
            val updatedTree = runtime.runUiAction(loaded, sessionId, seq, actionId, value, userGesture)
            val completionEpoch = synchronizedBlock(lock) {
                if (closed || runtime.activeGeneration(pluginId) != generation) return@synchronizedBlock null
                if (seq < maxOf(latestInputSeq, latestAppliedSeq)) return@synchronizedBlock null
                // Invalidation may already have displayed an intermediate state.
                if (updatedTree != null && renderEpoch != actionEpoch) ++renderEpoch else actionEpoch
            } ?: return
            if (completionEpoch == actionEpoch) {
                runtime.recordSuccess(loaded)
                if (updatedTree != null) applyRenderWithEpoch(seq, actionEpoch, updatedTree)
            } else {
                renderAndApply(seq, completionEpoch, completion = true)
            }
        } finally {
            synchronizedBlock(lock) {
                if (runningActionSeq == seq) runningActionSeq = null
            }
        }
    }

    suspend fun dispatchBack(): Boolean {
        val active = synchronizedBlock(lock) {
            !closed && runtime.activeGeneration(pluginId) == generation
        }
        if (!active) return false
        return runtime.runUiBack(loaded, sessionId)
    }

    suspend fun onLifecycle(event: String) {
        if (event == "destroy") {
            val shouldRun = synchronizedBlock(lock) {
                pendingLifecycleEvents.clear()
                !closed && runtime.activeGeneration(pluginId) == generation
            }
            if (!shouldRun) return
            try {
                lifecycleMutex.withLock {
                    runtime.runUiLifecycle(loaded, sessionId, event)
                }
            } finally {
                close()
            }
            return
        }
        val shouldDispatchNow = synchronizedBlock(lock) {
            if (closed || runtime.activeGeneration(pluginId) != generation) return@synchronizedBlock null
            if (lifecyclePhase != LifecyclePhase.RUNNING) {
                if (pendingLifecycleEvents.size >= MAX_PENDING_LIFECYCLE_EVENTS) {
                    pendingLifecycleEvents.removeAt(0)
                }
                pendingLifecycleEvents += event
                false
            } else {
                true
            }
        } ?: return
        if (shouldDispatchNow) {
            lifecycleMutex.withLock {
                val active = synchronizedBlock(lock) {
                    !closed && runtime.activeGeneration(pluginId) == generation
                }
                if (active) {
                    runtime.runUiLifecycle(loaded, sessionId, event)
                }
            }
        }
    }

    /** Marks the session closed and dispatches `onLifecycle("destroy")` on the plugin scope before unregistering. */
    fun destroyAsync() {
        val shouldNotify = synchronizedBlock(lock) {
            if (closed) return@synchronizedBlock false
            closed = true
            pendingLifecycleEvents.clear()
            coalesceJob?.cancel()
            coalesceJob = null
            runtime.activeGeneration(pluginId) == generation
        }
        if (!shouldNotify) {
            runtime.unregisterSession(loaded, sessionId)
            return
        }
        loaded.scope.launch(runtime.dispatcher) {
            try {
                runtime.runUiLifecycle(loaded, sessionId, "destroy")
            } catch (_: CancellationException) {
                // Plugin retired while destroying session.
            } catch (_: Exception) {
                // Teardown errors must not prevent unregistering the session.
            } finally {
                runtime.unregisterSession(loaded, sessionId)
            }
        }
    }

    /**
     * Applies a rendered UiNode JSON tree if the session is still open, bound to the active
     * plugin generation, within the tree byte budget, and not older than the latest input/applied seq.
     */
    fun applyRender(appliedSeq: Long, treeJson: String): Boolean =
        applyRenderWithEpoch(appliedSeq, expectedEpoch = null, treeJson = treeJson)

    private fun applyRenderWithEpoch(
        appliedSeq: Long,
        expectedEpoch: Long?,
        treeJson: String,
    ): Boolean {
        val maxBytes = runtime.limits.maxTreeJsonBytes
        val oversized = treeJson.length > maxBytes || treeJson.encodeToByteArray().size > maxBytes
        val acceptedEpoch = synchronizedBlock(lock) {
            if (closed) return@synchronizedBlock null
            if (runtime.activeGeneration(pluginId) != generation) return@synchronizedBlock null
            val minAcceptedSeq = maxOf(latestAppliedSeq, latestInputSeq)
            if (appliedSeq < minAcceptedSeq) return@synchronizedBlock null
            val epoch = expectedEpoch ?: ++renderEpoch
            if (epoch < lastAppliedRenderEpoch) return@synchronizedBlock null
            if (!oversized) {
                latestAppliedSeq = appliedSeq
                lastAppliedRenderEpoch = epoch
            }
            epoch
        } ?: return false
        if (oversized) {
            notifyFault("tree_too_large")
            return false
        }
        return publishTree(appliedSeq, acceptedEpoch, treeJson)
    }

    private fun publishTree(appliedSeq: Long, epoch: Long, treeJson: String): Boolean {
        var accepted = false
        val shouldDrain = synchronizedBlock(publishLock) {
            val minPublishSeq = maxOf(lastPublishedSeq, pendingPublishSeq)
            val minPublishEpoch = when {
                lastPublishedSeq > pendingPublishSeq -> lastPublishedEpoch
                pendingPublishSeq > lastPublishedSeq -> pendingPublishEpoch
                else -> maxOf(lastPublishedEpoch, pendingPublishEpoch)
            }
            val isStale = appliedSeq < minPublishSeq ||
                (appliedSeq == minPublishSeq && epoch < minPublishEpoch)
            if (isStale) return@synchronizedBlock false
            accepted = true
            pendingPublishSeq = appliedSeq
            pendingPublishEpoch = epoch
            pendingPublishTree = treeJson
            if (publishing) return@synchronizedBlock false
            publishing = true
            true
        }
        if (shouldDrain) {
            drainPendingPublishes()
        }
        return accepted
    }

    private fun drainPendingPublishes() {
        while (true) {
            val nextTree = synchronizedBlock(publishLock) {
                val tree = pendingPublishTree
                if (tree == null) {
                    publishing = false
                    null
                } else {
                    lastPublishedSeq = pendingPublishSeq
                    lastPublishedEpoch = pendingPublishEpoch
                    pendingPublishTree = null
                    tree
                }
            } ?: return
            val alive = synchronizedBlock(lock) {
                !closed && runtime.activeGeneration(pluginId) == generation
            }
            if (!alive) {
                synchronizedBlock(publishLock) {
                    pendingPublishTree = null
                    publishing = false
                }
                return
            }
            try {
                onTreeJson(nextTree)
            } catch (e: Throwable) {
                synchronizedBlock(publishLock) {
                    publishing = false
                }
                throw e
            }
        }
    }

    internal fun scheduleInvalidate(appliedSeq: Long) {
        synchronizedBlock(lock) {
            if (closed || runtime.activeGeneration(pluginId) != generation) return@synchronizedBlock
            val minAcceptedSeq = maxOf(latestAppliedSeq, latestInputSeq)
            if (appliedSeq < minAcceptedSeq) return@synchronizedBlock
            if (appliedSeq > pendingInvalidateSeq) {
                pendingInvalidateSeq = appliedSeq
            }
            if (coalesceJob?.isActive == true) return@synchronizedBlock
            coalesceJob = loaded.scope.launch(runtime.dispatcher) {
                flushPendingInvalidate()
            }
        }
    }

    private suspend fun flushPendingInvalidate() {
        delay(runtime.limits.invalidateCoalesceMs)
        val (seqToRender, myEpoch) = takePendingInvalidateSeq() ?: return
        renderAndApply(seqToRender, myEpoch)
    }

    private suspend fun renderAndApply(seqToRender: Long, myEpoch: Long, completion: Boolean = false) {
        try {
            // A successful intermediate render is only a partial result for the current input.
            val resetOnSuccess = completion || synchronizedBlock(lock) { runningActionSeq != seqToRender }
            val tree = runtime.runUiRender(loaded, sessionId, resetOnSuccess)
            applyRenderWithEpoch(seqToRender, myEpoch, tree)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PluginJsTimeoutException) {
            if (completion) throw e
            // Background invalidation has no caller. The runtime still counts the timeout.
        } catch (e: PluginJsFaultException) {
            notifyFault(e.reason)
        } catch (e: Exception) {
            notifyFault(e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "render_failed")
        }
    }

    private fun takePendingInvalidateSeq(): Pair<Long, Long>? = synchronizedBlock(lock) {
        coalesceJob = null
        if (closed || runtime.activeGeneration(pluginId) != generation) {
            pendingInvalidateSeq = -1L
            return@synchronizedBlock null
        }
        val seq = pendingInvalidateSeq
        pendingInvalidateSeq = -1L
        val minSeq = maxOf(latestAppliedSeq, latestInputSeq)
        if (seq < minSeq) null else seq to ++renderEpoch
    }

    fun close() {
        val jobToCancel = synchronizedBlock(lock) {
            if (closed) return@synchronizedBlock null
            closed = true
            pendingLifecycleEvents.clear()
            pendingInvalidateSeq = -1L
            coalesceJob.also { coalesceJob = null }
        }
        jobToCancel?.cancel()
        runtime.unregisterSession(loaded, sessionId)
    }

    internal fun closeFromRuntime() {
        val jobToCancel = synchronizedBlock(lock) {
            if (closed) return@synchronizedBlock null
            closed = true
            pendingLifecycleEvents.clear()
            pendingInvalidateSeq = -1L
            coalesceJob.also { coalesceJob = null }
        }
        jobToCancel?.cancel()
    }

    internal fun notifyFault(reason: String) {
        val shouldNotify = synchronizedBlock(lock) {
            if (faultNotified) return@synchronizedBlock false
            faultNotified = true
            true
        }
        if (shouldNotify) {
            onFault(reason)
        }
    }

    private companion object {
        const val MAX_PENDING_LIFECYCLE_EVENTS = 16
    }
}
