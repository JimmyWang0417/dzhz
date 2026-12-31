package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    private val lock = Any()
    private val publishLock = Any()
    private var closed = false
    private var faultNotified = false
    private var latestInputSeq: Long = 0L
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
    }

    suspend fun dispatchAction(actionId: String, value: String?, userGesture: Boolean = true) {
        val (seq, actionEpoch) = synchronizedBlock(lock) {
            if (closed || runtime.activeGeneration(pluginId) != generation) return@synchronizedBlock null
            ++latestInputSeq to ++renderEpoch
        } ?: return
        val updatedTree = runtime.runUiAction(loaded, sessionId, seq, actionId, value, userGesture) ?: return
        val completionEpoch = synchronizedBlock(lock) {
            if (closed || runtime.activeGeneration(pluginId) != generation) return@synchronizedBlock null
            if (seq < maxOf(latestInputSeq, latestAppliedSeq)) return@synchronizedBlock null
            // An invalidate may have published a loading state or still be rendering it.
            // Take a fresh snapshot after the action instead of replaying either stale tree.
            if (renderEpoch == actionEpoch) actionEpoch else ++renderEpoch
        } ?: return
        if (completionEpoch == actionEpoch) {
            applyRenderWithEpoch(seq, actionEpoch, updatedTree)
        } else {
            renderAndApply(seq, completionEpoch)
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
        val active = synchronizedBlock(lock) {
            !closed && runtime.activeGeneration(pluginId) == generation
        }
        if (!active) return
        if (event == "destroy") {
            try {
                runtime.runUiLifecycle(loaded, sessionId, event)
            } finally {
                close()
            }
        } else {
            runtime.runUiLifecycle(loaded, sessionId, event)
        }
    }

    /** Marks the session closed and dispatches `onLifecycle("destroy")` on the plugin scope before unregistering. */
    fun destroyAsync() {
        val shouldNotify = synchronizedBlock(lock) {
            if (closed) return@synchronizedBlock false
            closed = true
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

    private suspend fun renderAndApply(seqToRender: Long, myEpoch: Long) {
        try {
            val tree = runtime.runUiRender(loaded, sessionId)
            applyRenderWithEpoch(seqToRender, myEpoch, tree)
        } catch (e: CancellationException) {
            throw e
        } catch (_: PluginJsTimeoutException) {
            // Circuit breaker tracks consecutive timeouts and notifies onFault when tripped.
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
}
