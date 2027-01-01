package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.synchronizedBlock
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

internal const val JS_RUNTIME_PROTOCOL_V1 = "js-v1"

data class PluginJsLimits(
    val uiTimeoutMs: Long = 200L,
    val asyncTimeoutMs: Long = 5_000L,
    val maxHeapBytes: Long = 16L * 1024 * 1024,
    val maxTreeJsonBytes: Int = 512 * 1024,
    val maxConsecutiveTimeouts: Int = 3,
    val invalidateCoalesceMs: Long = 16L,
)

enum class DistributionChannel {
    OPEN_SOURCE_SIDELOAD,
    BETA_PREVIEW,
    APP_STORE_STRICT,
}

data class PluginJsChannelPolicy(
    val channel: DistributionChannel,
    val allowJsPlugins: Boolean = channel != DistributionChannel.APP_STORE_STRICT,
)

data class PluginJsCodeCacheKey(
    val pluginId: String,
    val versionCode: Int,
    val engineVersion: String,
    val scriptSha256: String,
)

interface PluginJsCodeCache {
    fun read(key: PluginJsCodeCacheKey): ByteArray?
    fun write(key: PluginJsCodeCacheKey, bytes: ByteArray)
    fun evictPlugin(pluginId: String)
}

interface PluginJsHostBridge {
    fun hasCapability(capId: String): Boolean
    suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean): String
    fun onInvalidate(sessionId: String, appliedSeq: Long)
}

data class PluginJsMeta(
    val pluginId: String,
    val versionCode: Int,
    val hostVersionCode: Int,
    val platform: String,
    val isDarkTheme: Boolean,
    val primaryColor: Int,
)

interface PluginJsSandboxInstance {
    suspend fun evaluateModule(
        source: String,
        entryName: String,
        cachedBytecode: ByteArray? = null,
    ): ByteArray?

    suspend fun openPage(pageId: String, sessionId: String)

    suspend fun render(sessionId: String): String

    /** Returns an updated UiNode JSON tree, or null when the plugin calls invalidate asynchronously. */
    suspend fun onAction(
        sessionId: String,
        seq: Long,
        actionId: String,
        value: String?,
        userGesture: Boolean = true,
    ): String?

    suspend fun onBack(sessionId: String): Boolean

    suspend fun onLifecycle(sessionId: String, event: String)

    suspend fun executeTool(name: String, argsJson: String): String

    suspend fun onReminderElapsed(endsAtMs: Long)

    fun memoryUsageBytes(): Long

    fun close()
}

interface PluginJsEngine {
    val name: String
    val version: String
    fun createInstance(
        meta: PluginJsMeta,
        limits: PluginJsLimits,
        bridge: PluginJsHostBridge,
    ): PluginJsSandboxInstance
}

class PluginJsTimeoutException(message: String) : IllegalStateException(message)

class PluginJsFaultException(val reason: String) : IllegalStateException(reason)

/**
 * Platform-neutral runtime host managing isolated JS plugin instances, generation fencing,
 * bytecode caching, channel gating, timeouts, and memory circuit breakers.
 */
class PluginJsRuntime(
    private val engine: PluginJsEngine,
    val limits: PluginJsLimits = PluginJsLimits(),
    private val policy: PluginJsChannelPolicy = PluginJsChannelPolicy(DistributionChannel.OPEN_SOURCE_SIDELOAD),
    private val codeCache: PluginJsCodeCache? = null,
    internal val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    internal val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val hostVersionCode: Int = 0,
    private val platform: String = "kmp",
    private val isDarkTheme: Boolean = false,
    private val primaryColor: Int = 0,
) {
    internal class LoadedPlugin(
        val pluginId: String,
        val versionCode: Int,
        val generation: Long,
        val instance: PluginJsSandboxInstance,
        val scope: CoroutineScope,
        var consecutiveTimeouts: Int = 0,
        var faulted: Boolean = false,
        var faultReason: String? = null,
        val sessions: MutableMap<String, PluginJsPageSession> = mutableMapOf(),
    )

    private val lock = Any()
    private var nextGeneration: Long = 1L
    private var nextSessionSeq: Long = 1L
    private val activePlugins = mutableMapOf<String, LoadedPlugin>()
    private val loadingGenerations = mutableMapOf<String, Long>()
    private val loadingPlugins = mutableMapOf<String, LoadedPlugin>()
    private val inflightLoads = mutableMapOf<String, CompletableDeferred<Long>>()

    fun isJsAllowed(): Boolean = policy.allowJsPlugins

    fun activeGeneration(pluginId: String): Long? = synchronizedBlock(lock) {
        activePlugins[pluginId]?.takeIf { !it.faulted }?.generation
    }

    /**
     * Single-flight coalescing wrapper around [loadPlugin] so concurrent callers for the same
     * [pluginId] share one load instead of racing through `retirePlugin`.
     * When [forceReload] is true, waits for any in-flight load to settle before starting a fresh load.
     */
    suspend fun ensurePluginLoaded(
        pluginId: String,
        forceReload: Boolean = false,
        loader: suspend () -> Long,
    ): Long {
        while (true) {
            when (val action = selectLoadAction(pluginId, forceReload)) {
                is LoadAction.Ready -> return action.generation
                is LoadAction.Await -> {
                    val settled = awaitInflightLoad(action)
                    if (!action.retry && settled != null) return settled
                }
                is LoadAction.Run -> return runTrackedLoad(pluginId, action.deferred, loader)
            }
        }
    }

    private fun selectLoadAction(pluginId: String, forceReload: Boolean): LoadAction = synchronizedBlock(lock) {
        val active = activePlugins[pluginId]?.takeIf { !it.faulted }?.generation
        if (!forceReload && active != null) {
            return@synchronizedBlock LoadAction.Ready(active)
        }
        val inflight = inflightLoads[pluginId]
        if (inflight != null) {
            return@synchronizedBlock LoadAction.Await(inflight, retry = forceReload)
        }
        val created = CompletableDeferred<Long>()
        inflightLoads[pluginId] = created
        LoadAction.Run(created)
    }

    private suspend fun awaitInflightLoad(action: LoadAction.Await): Long? = try {
        action.deferred.await()
    } catch (_: LoaderCancelledException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        if (!action.retry) throw e
        null
    }

    private suspend fun runTrackedLoad(
        pluginId: String,
        deferred: CompletableDeferred<Long>,
        loader: suspend () -> Long,
    ): Long = try {
        val generation = loader()
        deferred.complete(generation)
        generation
    } catch (cancel: CancellationException) {
        deferred.completeExceptionally(LoaderCancelledException(cancel))
        throw cancel
    } catch (t: Throwable) {
        deferred.completeExceptionally(t)
        throw t
    } finally {
        synchronizedBlock(lock) {
            if (inflightLoads[pluginId] === deferred) {
                inflightLoads.remove(pluginId)
            }
        }
    }

    private class LoaderCancelledException(cause: CancellationException) : Exception(cause)

    private sealed class LoadAction {
        data class Ready(val generation: Long) : LoadAction()
        data class Await(val deferred: CompletableDeferred<Long>, val retry: Boolean) : LoadAction()
        data class Run(val deferred: CompletableDeferred<Long>) : LoadAction()
    }

    private fun isGenerationAllowed(pluginId: String, generation: Long): Boolean = synchronizedBlock(lock) {
        activePlugins[pluginId]?.takeIf { !it.faulted }?.generation == generation ||
            loadingGenerations[pluginId] == generation
    }

    suspend fun loadPlugin(
        record: PluginRecord,
        scriptSource: String,
        scriptSha256: String,
        bridgeFactory: (generation: Long) -> PluginJsHostBridge,
    ): Long {
        validateLoadableJsRecord(record)

        // Retire any previous generation before provisioning the replacement instance.
        retirePlugin(record.id, uninstall = false)

        val generation = synchronizedBlock(lock) {
            nextGeneration++.also { loadingGenerations[record.id] = it }
        }
        val rawBridge = bridgeFactory(generation)
        val loaded = createAndRegisterInstance(record, generation, rawBridge)
        evaluateAndCacheModule(loaded, record, scriptSource, scriptSha256)
        return generation
    }

    private fun validateLoadableJsRecord(record: PluginRecord) {
        check(isJsAllowed()) { "js_plugins_disabled_by_channel_policy" }
        require(record.enabled && record.manifest.isJs && record.manifest.jsRuntime == JS_RUNTIME_PROTOCOL_V1) {
            "plugin_not_loadable_js:${record.id}"
        }
    }

    private fun buildPluginMeta(record: PluginRecord): PluginJsMeta = PluginJsMeta(
        pluginId = record.id,
        versionCode = record.versionCode,
        hostVersionCode = hostVersionCode,
        platform = platform,
        isDarkTheme = isDarkTheme,
        primaryColor = primaryColor,
    )

    private fun findActiveSession(
        pluginId: String,
        generation: Long,
        sessionId: String,
    ): PluginJsPageSession? = synchronizedBlock(lock) {
        val current = activePlugins[pluginId]
        if (current == null || current.generation != generation || current.faulted) {
            return@synchronizedBlock null
        }
        current.sessions[sessionId]
    }

    private fun createGuardedBridge(
        pluginId: String,
        generation: Long,
        rawBridge: PluginJsHostBridge,
    ): PluginJsHostBridge = object : PluginJsHostBridge {
        override fun hasCapability(capId: String): Boolean {
            if (!isGenerationAllowed(pluginId, generation)) return false
            return rawBridge.hasCapability(capId)
        }

        override suspend fun invoke(
            capId: String,
            method: String,
            argsJson: String,
            inUserGesture: Boolean,
        ): String {
            if (!isGenerationAllowed(pluginId, generation)) {
                return """{"ok":false,"error":"plugin_retired"}"""
            }
            val result = rawBridge.invoke(capId, method, argsJson, inUserGesture)
            return if (!isGenerationAllowed(pluginId, generation)) {
                """{"ok":false,"error":"plugin_retired"}"""
            } else {
                result
            }
        }

        override fun onInvalidate(sessionId: String, appliedSeq: Long) {
            findActiveSession(pluginId, generation, sessionId)?.scheduleInvalidate(appliedSeq)
        }
    }

    private fun createAndRegisterInstance(
        record: PluginRecord,
        generation: Long,
        rawBridge: PluginJsHostBridge,
    ): LoadedPlugin {
        val meta = buildPluginMeta(record)
        val guardedBridge = createGuardedBridge(record.id, generation, rawBridge)
        val instance = try {
            engine.createInstance(meta, limits, guardedBridge)
        } catch (e: Throwable) {
            synchronizedBlock(lock) {
                if (loadingGenerations[record.id] == generation) loadingGenerations.remove(record.id)
            }
            throw e
        }
        val loaded = LoadedPlugin(
            pluginId = record.id,
            versionCode = record.versionCode,
            generation = generation,
            instance = instance,
            scope = CoroutineScope(SupervisorJob() + dispatcher),
        )
        val accepted = synchronizedBlock(lock) {
            if (loadingGenerations[record.id] != generation) {
                false
            } else {
                loadingPlugins[record.id] = loaded
                true
            }
        }
        if (!accepted) {
            loaded.scope.cancel()
            runCatching { instance.close() }
            throw PluginJsFaultException("plugin_retired_during_load:${record.id}")
        }
        return loaded
    }

    private suspend fun evaluateAndCacheModule(
        loaded: LoadedPlugin,
        record: PluginRecord,
        scriptSource: String,
        scriptSha256: String,
    ) {
        val cacheKey = PluginJsCodeCacheKey(
            pluginId = record.id,
            versionCode = record.versionCode,
            engineVersion = engine.version,
            scriptSha256 = scriptSha256,
        )
        val entryName = record.manifest.jsEntry.ifBlank { "plugin.mjs" }
        try {
            val cachedBytecode = runCatching { codeCache?.read(cacheKey) }.getOrNull()
            val producedBytecode = withContext(dispatcher) {
                withTimeout(limits.asyncTimeoutMs) {
                    loaded.instance.evaluateModule(scriptSource, entryName, cachedBytecode)
                }
            }
            verifyLoadedStateAndCache(loaded, cacheKey, producedBytecode)
        } catch (_: TimeoutCancellationException) {
            tripFault(loaded, "load_timeout")
            throw PluginJsTimeoutException("load_timeout:${record.id}")
        } catch (e: PluginJsTimeoutException) {
            tripFault(loaded, "load_timeout")
            throw e
        } catch (e: CancellationException) {
            tripFault(loaded, "load_cancelled")
            throw e
        } catch (e: Throwable) {
            tripFault(loaded, e.message ?: "load_failed")
            throw e
        }
    }

    private fun verifyLoadedStateAndCache(
        loaded: LoadedPlugin,
        cacheKey: PluginJsCodeCacheKey,
        producedBytecode: ByteArray?,
    ) {
        if (loaded.instance.memoryUsageBytes() > limits.maxHeapBytes) {
            tripFault(loaded, "memory_limit_exceeded")
            throw PluginJsFaultException("memory_limit_exceeded")
        }
        val displaced = synchronizedBlock(lock) {
            if (loaded.faulted || loadingGenerations[loaded.pluginId] != loaded.generation) {
                throw PluginJsFaultException("plugin_retired_during_load")
            }
            loadingGenerations.remove(loaded.pluginId)
            loadingPlugins.remove(loaded.pluginId)
            // Another load can promote while retirePlugin is closing the old sandbox.
            activePlugins.put(loaded.pluginId, loaded)
        }
        if (displaced != null && displaced !== loaded) {
            closeGeneration(displaced, "retired", notifyFault = false)
        }
        if (producedBytecode != null) {
            runCatching { codeCache?.write(cacheKey, producedBytecode) }
        }
    }

    fun openPageSession(
        pluginId: String,
        pageId: String,
        onTreeJson: (String) -> Unit,
        onFault: (String) -> Unit = {},
    ): PluginJsPageSession {
        val loaded = requireActivePlugin(pluginId)
        val sessionId = synchronizedBlock(lock) {
            check(activePlugins[pluginId] === loaded && !loaded.faulted) {
                "plugin_not_loaded:$pluginId"
            }
            "$pluginId:${loaded.generation}:${nextSessionSeq++}"
        }
        val session = PluginJsPageSession(
            runtime = this,
            loaded = loaded,
            sessionId = sessionId,
            pluginId = pluginId,
            pageId = pageId,
            generation = loaded.generation,
            onTreeJson = onTreeJson,
            onFault = onFault,
        )
        synchronizedBlock(lock) {
            if (activePlugins[pluginId] !== loaded || loaded.faulted) {
                throw PluginJsFaultException(loaded.faultReason ?: "plugin_retired")
            }
            loaded.sessions[sessionId] = session
        }
        return session
    }

    suspend fun executeTool(pluginId: String, toolName: String, argsJson: String): String {
        val loaded = requireActivePlugin(pluginId)
        return runWithTimeout(loaded, limits.asyncTimeoutMs, "tool_timeout") {
            loaded.instance.executeTool(toolName, argsJson)
        }
    }

    suspend fun notifyReminderElapsed(pluginId: String, endsAtMs: Long): Boolean {
        val loaded = synchronizedBlock(lock) {
            activePlugins[pluginId]?.takeIf { !it.faulted }
        } ?: return false
        return try {
            runWithTimeout(loaded, limits.asyncTimeoutMs, "reminder_timeout") {
                loaded.instance.onReminderElapsed(endsAtMs)
            }
            true
        } catch (_: PluginJsTimeoutException) {
            false
        } catch (_: PluginJsFaultException) {
            false
        }
    }

    fun retirePlugin(pluginId: String, uninstall: Boolean = false) {
        val (initializing, loaded, sessions) = synchronizedBlock(lock) {
            loadingGenerations.remove(pluginId)
            val init = loadingPlugins.remove(pluginId)
            if (init != null && !init.faulted) {
                init.faulted = true
                init.faultReason = if (uninstall) "uninstalled" else "retired"
            }
            val current = activePlugins.remove(pluginId)
            if (current == null) {
                return@synchronizedBlock Triple(init, null, emptyList())
            }
            current.faulted = true
            current.faultReason = if (uninstall) "uninstalled" else "retired"
            val snapshot = current.sessions.values.toList()
            current.sessions.clear()
            Triple(init, current, snapshot)
        }
        for (session in sessions) {
            session.closeFromRuntime()
        }
        if (initializing != null && initializing !== loaded) {
            initializing.scope.cancel()
            runCatching { initializing.instance.close() }
        }
        if (loaded != null) {
            loaded.scope.cancel()
            runCatching { loaded.instance.close() }
        }
        if (uninstall) {
            codeCache?.evictPlugin(pluginId)
        }
    }

    internal fun unregisterSession(loaded: LoadedPlugin, sessionId: String) {
        synchronizedBlock(lock) {
            loaded.sessions.remove(sessionId)
        }
    }

    internal suspend fun runUiOpenAndRender(
        loaded: LoadedPlugin,
        pageId: String,
        sessionId: String,
    ): String = runWithTimeout(loaded, limits.uiTimeoutMs, "ui_open_timeout") {
        loaded.instance.openPage(pageId, sessionId)
        loaded.instance.render(sessionId)
    }

    internal suspend fun runUiRender(
        loaded: LoadedPlugin,
        sessionId: String,
        resetOnSuccess: Boolean,
    ): String = runWithTimeout(loaded, limits.uiTimeoutMs, "ui_render_timeout", resetOnSuccess) {
        loaded.instance.render(sessionId)
    }

    internal suspend fun runUiAction(
        loaded: LoadedPlugin,
        sessionId: String,
        seq: Long,
        actionId: String,
        value: String?,
        userGesture: Boolean = true,
    ): String? = runWithTimeout(loaded, limits.uiTimeoutMs, "ui_action_timeout", resetOnSuccess = false) {
        loaded.instance.onAction(sessionId, seq, actionId, value, userGesture)
    }

    internal suspend fun runUiBack(
        loaded: LoadedPlugin,
        sessionId: String,
    ): Boolean = runWithTimeout(loaded, limits.uiTimeoutMs, "ui_back_timeout") {
        loaded.instance.onBack(sessionId)
    }

    internal suspend fun runUiLifecycle(
        loaded: LoadedPlugin,
        sessionId: String,
        event: String,
    ) {
        runWithTimeout(loaded, limits.uiTimeoutMs, "ui_lifecycle_timeout") {
            loaded.instance.onLifecycle(sessionId, event)
        }
    }

    private fun requireActivePlugin(pluginId: String): LoadedPlugin = synchronizedBlock(lock) {
        val loaded = activePlugins[pluginId]
            ?: throw PluginJsFaultException("plugin_not_loaded:$pluginId")
        if (loaded.faulted) {
            throw PluginJsFaultException(loaded.faultReason ?: "plugin_faulted:$pluginId")
        }
        loaded
    }

    private fun checkActiveAndMemory(loaded: LoadedPlugin) {
        val reason = synchronizedBlock(lock) {
            if (loaded.faulted || activePlugins[loaded.pluginId] !== loaded) {
                loaded.faultReason ?: "plugin_retired"
            } else {
                null
            }
        }
        if (reason != null) throw PluginJsFaultException(reason)

        if (loaded.instance.memoryUsageBytes() > limits.maxHeapBytes) {
            tripFault(loaded, "memory_limit_exceeded")
            throw PluginJsFaultException("memory_limit_exceeded")
        }
    }

    private suspend fun <T> runWithTimeout(
        loaded: LoadedPlugin,
        timeoutMs: Long,
        label: String,
        resetOnSuccess: Boolean = true,
        block: suspend () -> T,
    ): T {
        checkActiveAndMemory(loaded)
        val wrapped = withContext(dispatcher) {
            try {
                withTimeoutOrNull(timeoutMs) { Result.success(block()) }
            } catch (e: PluginJsTimeoutException) {
                recordTimeout(loaded, label)
                throw e
            }
        }
        if (wrapped == null) {
            recordTimeout(loaded, label)
            throw PluginJsTimeoutException("$label:${loaded.pluginId}")
        }
        val result = wrapped.getOrThrow()
        checkActiveAndMemory(loaded)
        if (resetOnSuccess) recordSuccess(loaded)
        return result
    }

    internal fun recordSuccess(loaded: LoadedPlugin) {
        synchronizedBlock(lock) {
            if (activePlugins[loaded.pluginId] === loaded && !loaded.faulted) {
                loaded.consecutiveTimeouts = 0
            }
        }
    }

    private fun recordTimeout(loaded: LoadedPlugin, label: String) {
        val tripped = synchronizedBlock(lock) {
            if (loaded.faulted || activePlugins[loaded.pluginId] !== loaded) return@synchronizedBlock false
            loaded.consecutiveTimeouts++
            loaded.consecutiveTimeouts >= limits.maxConsecutiveTimeouts
        }
        if (tripped) {
            tripFault(loaded, "consecutive_timeouts:$label")
        }
    }

    private fun tripFault(loaded: LoadedPlugin, reason: String) =
        closeGeneration(loaded, reason, notifyFault = true)

    private fun closeGeneration(loaded: LoadedPlugin, reason: String, notifyFault: Boolean) {
        val sessions = synchronizedBlock(lock) {
            if (loaded.faulted) return@synchronizedBlock null
            loaded.faulted = true
            loaded.faultReason = reason
            if (loadingGenerations[loaded.pluginId] == loaded.generation) {
                loadingGenerations.remove(loaded.pluginId)
            }
            if (loadingPlugins[loaded.pluginId] === loaded) {
                loadingPlugins.remove(loaded.pluginId)
            }
            if (activePlugins[loaded.pluginId] === loaded) {
                activePlugins.remove(loaded.pluginId)
            }
            val snapshot = loaded.sessions.values.toList()
            loaded.sessions.clear()
            snapshot
        } ?: return

        for (session in sessions) {
            session.closeFromRuntime()
        }
        loaded.scope.cancel()
        runCatching { loaded.instance.close() }
        if (notifyFault) sessions.forEach { it.notifyFault(reason) }
    }
}
