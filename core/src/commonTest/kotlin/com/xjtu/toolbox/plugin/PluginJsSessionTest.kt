package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.plugin.sdk.CrossPlatformJsHarness
import com.xjtu.toolbox.plugin.sdk.CrossPlatformPlugin
import com.xjtu.toolbox.plugin.sdk.CrossPlatformPluginContext
import com.xjtu.toolbox.plugin.sdk.CrossPlatformPluginEntry
import com.xjtu.toolbox.plugin.sdk.CrossPlatformPluginPage
import com.xjtu.toolbox.plugin.sdk.CrossPlatformPluginTool
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalCoroutinesApi::class)
class PluginJsSessionTest {
    private fun jsRecord(
        id: String = "top.dzhz.demo",
        versionCode: Int = 1,
        enabled: Boolean = true,
        runtime: String = "js-v1",
        pages: List<PluginPageManifest> = listOf(PluginPageManifest("main", "Demo")),
    ): PluginRecord = PluginRecord(
        id = id,
        versionCode = versionCode,
        versionName = "$versionCode.0.0",
        enabled = enabled,
        manifest = PluginManifest(
            id = id,
            name = "Demo",
            type = "js",
            version = "$versionCode.0.0",
            versionCode = versionCode,
            pages = pages,
            jsEntry = "plugin.mjs",
            jsRuntime = runtime,
        ),
    )

    private class FakeCodeCache : PluginJsCodeCache {
        val store = mutableMapOf<PluginJsCodeCacheKey, ByteArray>()
        val evicted = mutableListOf<String>()

        override fun read(key: PluginJsCodeCacheKey): ByteArray? = store[key]?.copyOf()

        override fun write(key: PluginJsCodeCacheKey, bytes: ByteArray) {
            store[key] = bytes.copyOf()
        }

        override fun evictPlugin(pluginId: String) {
            evicted += pluginId
            store.keys.removeAll { it.pluginId == pluginId }
        }
    }

    private class ScriptableSandbox(
        val meta: PluginJsMeta,
        val bridge: PluginJsHostBridge,
        val onActionHandler: suspend (sessionId: String, seq: Long, actionId: String, value: String?) -> String? = { _, _, _, _ -> "{}" },
        val onRenderHandler: suspend (sessionId: String) -> String = { """{"type":"text","text":"ok"}""" },
        val onToolHandler: suspend (name: String, argsJson: String) -> String = { _, _ -> "{}" },
        val onReminderHandler: suspend (Long) -> Unit = {},
        val memoryBytes: () -> Long = { 1024L },
        val bytecodeOut: ByteArray? = byteArrayOf(1, 2, 3),
    ) : PluginJsSandboxInstance {
        var closed = false
        var cachedBytecodeReceived: ByteArray? = null
        var renderCalls = 0
        val lifecycles = mutableListOf<String>()

        override suspend fun evaluateModule(
            source: String,
            entryName: String,
            cachedBytecode: ByteArray?,
        ): ByteArray? {
            cachedBytecodeReceived = cachedBytecode
            return bytecodeOut
        }

        override suspend fun openPage(pageId: String, sessionId: String) = Unit

        override suspend fun render(sessionId: String): String {
            renderCalls++
            return onRenderHandler(sessionId)
        }

        override suspend fun onAction(
            sessionId: String,
            seq: Long,
            actionId: String,
            value: String?,
            userGesture: Boolean,
        ): String? = onActionHandler(sessionId, seq, actionId, value)

        override suspend fun onBack(sessionId: String): Boolean = true

        override suspend fun onLifecycle(sessionId: String, event: String) {
            lifecycles += event
        }

        override suspend fun executeTool(name: String, argsJson: String): String = onToolHandler(name, argsJson)

        override suspend fun onReminderElapsed(endsAtMs: Long) = onReminderHandler(endsAtMs)

        override fun memoryUsageBytes(): Long = memoryBytes()

        override fun close() {
            closed = true
        }
    }

    @Test
    fun templateSearchDiscardsOutOfOrderLateChineseResult() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val rendered = mutableListOf<String>()
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(
                meta = meta,
                bridge = bridge,
                onActionHandler = { _, seq, _, value ->
                    if (seq == 1L) delay(150L) else delay(10L)
                    """{"type":"text","text":"$value"}"""
                },
            )
        }
        val runtime = PluginJsRuntime(engine = engine, dispatcher = dispatcher)
        runtime.loadPlugin(jsRecord("top.dzhz.search"), "export {}", "sha1") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) =
                    """{"ok":false,"error":"denied"}"""
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val session = runtime.openPageSession("top.dzhz.search", "main", onTreeJson = { rendered += it })
        session.start()

        val first = launch { session.dispatchAction("search", "高等数学") }
        val second = launch { session.dispatchAction("search", "线性代数") }
        first.join()
        second.join()

        assertTrue(rendered.last().contains("线性代数"))
        assertFalse(rendered.any { it.contains("高等数学") })

        // Oversized tree is dropped.
        assertFalse(session.applyRender(2L, "x".repeat(runtime.limits.maxTreeJsonBytes + 1)))
    }

    @Test
    fun pomodoroPersistsAcrossReloadHandlesOptionalPermissionsAndRevokesOnDisable() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val storage = mutableMapOf<String, String>()
        var reminderDeadline: Long? = null
        var focusUntil: Long? = null
        var allowOptionalCaps = false
        val cache = FakeCodeCache()
        lateinit var latestBridge: PluginJsHostBridge

        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance {
                latestBridge = bridge
                var state = "idle"
                return ScriptableSandbox(
                    meta = meta,
                    bridge = bridge,
                    onActionHandler = { _, _, actionId, _ ->
                        when (actionId) {
                            "start" -> {
                                state = "running:1500"
                                bridge.invoke("cap.storage", "write", state, false)
                                if (bridge.hasCapability("cap.reminder")) {
                                    bridge.invoke("cap.reminder", "sync", "1500000", false)
                                }
                                if (bridge.hasCapability("cap.focus_quiet")) {
                                    bridge.invoke("cap.focus_quiet", "set", "1500000", false)
                                }
                            }
                            "recover" -> {
                                state = bridge.invoke("cap.storage", "read", "{}", false)
                            }
                            "pause" -> {
                                state = "paused"
                                bridge.invoke("cap.storage", "write", state, false)
                                if (bridge.hasCapability("cap.reminder")) {
                                    bridge.invoke("cap.reminder", "sync", "1800000", false)
                                }
                                if (bridge.hasCapability("cap.focus_quiet")) {
                                    bridge.invoke("cap.focus_quiet", "set", "1800000", false)
                                }
                            }
                        }
                        """{"type":"text","text":"$state"}"""
                    },
                    onRenderHandler = { """{"type":"text","text":"$state"}""" },
                )
            }
        }

        val runtime = PluginJsRuntime(engine = engine, codeCache = cache, dispatcher = dispatcher)
        val bridgeFactory: (Long) -> PluginJsHostBridge = {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String): Boolean = when (capId) {
                    "cap.storage" -> true
                    "cap.reminder", "cap.focus_quiet" -> allowOptionalCaps
                    else -> false
                }

                override suspend fun invoke(
                    capId: String,
                    method: String,
                    argsJson: String,
                    inUserGesture: Boolean,
                ): String = when (capId) {
                    "cap.storage" -> {
                        if (method == "write") {
                            storage["state"] = argsJson
                            "ok"
                        } else {
                            storage["state"].orEmpty()
                        }
                    }
                    "cap.reminder" -> {
                        if (!allowOptionalCaps) return """{"ok":false,"error":"capability_denied"}"""
                        reminderDeadline = argsJson.toLongOrNull()
                        "ok"
                    }
                    "cap.focus_quiet" -> {
                        if (!allowOptionalCaps) return """{"ok":false,"error":"capability_denied"}"""
                        focusUntil = argsJson.toLongOrNull()
                        "ok"
                    }
                    else -> """{"ok":false,"error":"unknown_capability"}"""
                }

                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }

        val rec = jsRecord("top.dzhz.pomodoro", versionCode = 1)
        val rendered1 = mutableListOf<String>()
        runtime.loadPlugin(rec, "export {}", "sha-pomo", bridgeFactory)
        val session1 = runtime.openPageSession(rec.id, "main", onTreeJson = { rendered1 += it })
        session1.start()
        session1.dispatchAction("start", null)

        // With optional permissions denied, timer still runs and persists.
        assertEquals("running:1500", storage["state"])
        assertNull(reminderDeadline)
        assertNull(focusUntil)
        assertTrue(rendered1.last().contains("running:1500"))

        // Reload (simulating app restart) with optional permissions granted.
        allowOptionalCaps = true
        val gen1 = runtime.activeGeneration(rec.id)!!
        val gen2 = runtime.loadPlugin(rec.copy(versionCode = 2), "export {}", "sha-pomo", bridgeFactory)
        assertNotEquals(gen1, gen2)
        // Old session rejects updates after version update.
        assertFalse(session1.applyRender(99L, """{"type":"text","text":"stale"}"""))

        val rendered2 = mutableListOf<String>()
        val session2 = runtime.openPageSession(rec.id, "main", onTreeJson = { rendered2 += it })
        session2.start()
        session2.dispatchAction("recover", null)
        assertTrue(rendered2.last().contains("running:1500"))

        session2.dispatchAction("pause", null)
        assertEquals("paused", storage["state"])
        assertEquals(1800000L, reminderDeadline)
        assertEquals(1800000L, focusUntil)

        // Disable plugin: retire active session, revoke reminder/focus, ignore late callback, keep storage.
        val staleBridge = latestBridge
        runtime.retirePlugin(rec.id, uninstall = false)
        reminderDeadline = null
        focusUntil = null
        assertNull(runtime.activeGeneration(rec.id))
        assertEquals("paused", storage["state"])
        assertFalse(session2.applyRender(10L, """{"type":"text","text":"after-disable"}"""))
        staleBridge.onInvalidate(session2.sessionId, 10L)
        advanceUntilIdle()
        assertFalse(rendered2.any { it.contains("after-disable") })
        assertTrue(cache.evicted.isEmpty())

        // Uninstall evicts bytecode cache.
        runtime.retirePlugin(rec.id, uninstall = true)
        assertEquals(listOf(rec.id), cache.evicted)
    }

    @Test
    fun circuitBreakerTripsOnConsecutiveTimeoutsAndHeapLimit() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var shouldTimeout = true
        var heap = 1024L
        val faults = mutableListOf<String>()

        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(
                meta = meta,
                bridge = bridge,
                onActionHandler = { _, _, _, _ ->
                    if (shouldTimeout) delay(300L)
                    """{"type":"text","text":"ok"}"""
                },
                memoryBytes = { heap },
            )
        }
        val runtime = PluginJsRuntime(
            engine = engine,
            limits = PluginJsLimits(uiTimeoutMs = 200L, maxHeapBytes = 4096L, maxConsecutiveTimeouts = 3),
            dispatcher = dispatcher,
        )
        val noopBridge: (Long) -> PluginJsHostBridge = {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val rec = jsRecord("top.dzhz.slow")
        runtime.loadPlugin(rec, "export {}", "sha-slow", noopBridge)
        val session = runtime.openPageSession(rec.id, "main", onTreeJson = {}, onFault = { faults += it })
        session.start()

        // Two timeouts followed by a success resets counter.
        assertFailsWith<PluginJsTimeoutException> { session.dispatchAction("tick", null) }
        assertFailsWith<PluginJsTimeoutException> { session.dispatchAction("tick", null) }
        shouldTimeout = false
        session.dispatchAction("tick", null)
        assertTrue(faults.isEmpty())

        // Three consecutive timeouts trip circuit breaker.
        shouldTimeout = true
        assertFailsWith<PluginJsTimeoutException> { session.dispatchAction("tick", null) }
        assertFailsWith<PluginJsTimeoutException> { session.dispatchAction("tick", null) }
        assertFailsWith<PluginJsTimeoutException> { session.dispatchAction("tick", null) }
        assertEquals(1, faults.size)
        assertTrue(faults.single().startsWith("consecutive_timeouts"))
        assertNull(runtime.activeGeneration(rec.id))

        // Heap limit violation trips immediately.
        faults.clear()
        shouldTimeout = false
        runtime.loadPlugin(rec, "export {}", "sha-slow", noopBridge)
        val session2 = runtime.openPageSession(rec.id, "main", onTreeJson = {}, onFault = { faults += it })
        session2.start()
        heap = 8192L
        assertFailsWith<PluginJsFaultException> { session2.dispatchAction("alloc", null) }
        assertEquals(listOf("memory_limit_exceeded"), faults)
        assertNull(runtime.activeGeneration(rec.id))
    }

    @Test
    fun channelPolicyAndInvalidateCoalescingAndPageCloseWork() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        lateinit var sandbox: ScriptableSandbox
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(meta = meta, bridge = bridge).also { sandbox = it }
        }
        val strictRuntime = PluginJsRuntime(
            engine = engine,
            policy = PluginJsChannelPolicy(DistributionChannel.APP_STORE_STRICT),
            dispatcher = dispatcher,
        )
        assertFalse(strictRuntime.isJsAllowed())
        assertFailsWith<IllegalStateException> {
            strictRuntime.loadPlugin(jsRecord("top.dzhz.blocked"), "export {}", "sha") {
                object : PluginJsHostBridge {
                    override fun hasCapability(capId: String) = false
                    override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                    override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
                }
            }
        }

        val runtime = PluginJsRuntime(
            engine = engine,
            limits = PluginJsLimits(invalidateCoalesceMs = 16L),
            dispatcher = dispatcher,
        )
        runtime.loadPlugin(jsRecord("top.dzhz.burst"), "export {}", "sha") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val trees = mutableListOf<String>()
        val session = runtime.openPageSession("top.dzhz.burst", "main", onTreeJson = { trees += it })
        session.start()
        assertEquals(1, sandbox.renderCalls)

        // Five burst invalidates within 16ms coalesce into a single render.
        repeat(5) { sandbox.bridge.onInvalidate(session.sessionId, 0L) }
        advanceTimeBy(10L)
        runCurrent()
        assertEquals(1, sandbox.renderCalls)
        advanceTimeBy(10L)
        runCurrent()
        assertEquals(2, sandbox.renderCalls)

        session.close()
        assertFalse(session.applyRender(1L, """{"type":"text","text":"closed"}"""))
        sandbox.bridge.onInvalidate(session.sessionId, 1L)
        advanceTimeBy(32L)
        runCurrent()
        assertEquals(2, sandbox.renderCalls)
    }

    @Test
    fun seamAndHomeServicesAndCrossPlatformHarnessWork() {
        val assistant = PluginReaderAssistant(actionLabel = "伴读")
        val js = jsRecord("top.dzhz.jsreader", pages = listOf(PluginPageManifest("open", shortcut = true), PluginPageManifest("hidden", shortcut = false)))
            .let {
                it.copy(
                    manifest = it.manifest.copy(
                        apiVersion = 0,
                        readerAssistant = assistant,
                    ),
                )
            }
        val declarative = PluginRecord(
            id = "top.dzhz.decl",
            versionCode = 1,
            versionName = "1.0.0",
            manifest = PluginManifest(
                id = "top.dzhz.decl",
                name = "Decl",
                type = "declarative",
                versionCode = 1,
                apiVersion = 0,
                readerAssistant = assistant,
            ),
        )
        assertEquals(
            "top.dzhz.decl",
            PluginReaderExtensionSeam.resolveReaderAssistant(listOf(declarative), hostVersion = 120, supportedApi = 2)?.pluginId,
        )
        assertEquals(
            "top.dzhz.jsreader",
            PluginReaderExtensionSeam.resolveReaderAssistant(listOf(js), hostVersion = 120, supportedApi = 2)?.pluginId,
        )
        assertEquals(
            listOf(AppRoute.Plugin("top.dzhz.jsreader", "open")),
            pluginServices(listOf(js, declarative)).map { it.route },
        )

        val invalidated = mutableListOf<Pair<String, Long>>()
        val events = mutableListOf<String>()
        var reminded = 0L
        val entry = object : CrossPlatformPluginEntry {
            override fun create(context: CrossPlatformPluginContext): CrossPlatformPlugin = object : CrossPlatformPlugin {
                override fun pages(): List<CrossPlatformPluginPage> = listOf(
                    object : CrossPlatformPluginPage() {
                        private var count = 0
                        override fun id() = "main"
                        override fun render() = """{"count":$count}"""
                        override fun onAction(actionId: String, value: String?) {
                            if (actionId == "inc") {
                                count++
                                invalidate()
                            }
                        }
                        override fun onBack() = true
                        override fun onStart() { events += "start" }
                        override fun onResume() { events += "resume" }
                        override fun onPause() { events += "pause" }
                        override fun onStop() { events += "stop" }
                        override fun onDestroy() { events += "destroy" }
                    },
                )

                override fun tools(): List<CrossPlatformPluginTool> = listOf(
                    object : CrossPlatformPluginTool {
                        override fun name() = "echo"
                        override fun execute(argsJson: String) = "echo:$argsJson"
                    },
                )

                override fun onReminderElapsed(endsAtMs: Long) {
                    reminded = endsAtMs
                }
            }
        }
        val ctx = object : CrossPlatformPluginContext {
            override val pluginId = "top.dzhz.sdk"
            override val hostVersionCode = 120
            override val platform = "kmp"
            override val isDarkTheme = false
            override val primaryColor = 0
            override fun hasCapability(capId: String) = false
            override suspend fun invokeCapability(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
            override suspend fun readStorage(key: String): String? = null
            override suspend fun writeStorage(key: String, value: String) = true
            override suspend fun syncReminder(nextJson: String?, completedJson: String?, dismiss: Boolean) = true
            override suspend fun setFocusUntilMs(untilMs: Long?) = true
            override suspend fun schoolTool(name: String, argsJson: String) = "{}"
            override suspend fun currentUserProfile() = "{}"
            override suspend fun siteRequest(siteId: String, method: String, url: String, headersJson: String, body: String?) = "{}"
            override suspend fun openPackageFile(path: String): ByteArray? = null
            override fun toast(message: String) = Unit
            override fun log(message: String) = Unit
        }
        val harness = CrossPlatformJsHarness(entry, ctx) { s, seq -> invalidated += s to seq }
        harness.openPage("main", "s1")
        harness.onLifecycle("s1", "start")
        harness.onLifecycle("s1", "resume")
        assertEquals("""{"count":0}""", harness.renderJson("s1"))
        assertEquals("""{"count":1}""", harness.onAction("s1", 1L, "inc", null))
        assertEquals(listOf("s1" to 1L), invalidated)
        assertTrue(harness.onBack("s1"))
        assertEquals("echo:{}", harness.executeTool("echo", "{}"))
        harness.onReminderElapsed(42L)
        assertEquals(42L, reminded)
        harness.onLifecycle("s1", "pause")
        harness.onLifecycle("s1", "stop")
        harness.close()
        assertEquals(listOf("start", "resume", "pause", "stop", "destroy"), events)
    }

    @Test
    fun loadingGenerationIsIsolatedUntilEvaluateCompletes() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val rec = jsRecord("top.dzhz.loading")
        var activeDuringEval: Long? = -1L
        var hasCapDuringEval = false
        var invokeDuringEval = ""
        var openDuringEvalFailed = false
        lateinit var runtime: PluginJsRuntime
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = object : PluginJsSandboxInstance {
                override suspend fun evaluateModule(source: String, entryName: String, cachedBytecode: ByteArray?): ByteArray? {
                    activeDuringEval = runtime.activeGeneration(rec.id)
                    hasCapDuringEval = bridge.hasCapability("cap.storage")
                    invokeDuringEval = bridge.invoke("cap.storage", "read", "{}", false)
                    openDuringEvalFailed = runCatching {
                        runtime.openPageSession(rec.id, "main", onTreeJson = {})
                    }.exceptionOrNull() is PluginJsFaultException
                    return null
                }
                override suspend fun openPage(pageId: String, sessionId: String) = Unit
                override suspend fun render(sessionId: String) = "{}"
                override suspend fun onAction(sessionId: String, seq: Long, actionId: String, value: String?, userGesture: Boolean): String? = "{}"
                override suspend fun onBack(sessionId: String) = false
                override suspend fun onLifecycle(sessionId: String, event: String) = Unit
                override suspend fun executeTool(name: String, argsJson: String) = "{}"
                override suspend fun onReminderElapsed(endsAtMs: Long) = Unit
                override fun memoryUsageBytes() = 1024L
                override fun close() = Unit
            }
        }
        runtime = PluginJsRuntime(engine = engine, dispatcher = dispatcher)
        val gen = runtime.loadPlugin(rec, "export {}", "sha-load") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = capId == "cap.storage"
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "ok"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        assertNull(activeDuringEval)
        assertTrue(hasCapDuringEval)
        assertEquals("ok", invokeDuringEval)
        assertTrue(openDuringEvalFailed)
        assertEquals(gen, runtime.activeGeneration(rec.id))
    }

    @Test
    fun retiringDuringLoadRejectsPromotionAndClosesInstance() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val rec = jsRecord("top.dzhz.retire-load")
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var closedOnRetire = false
        lateinit var capturedBridge: PluginJsHostBridge
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance {
                capturedBridge = bridge
                return object : PluginJsSandboxInstance {
                    override suspend fun evaluateModule(source: String, entryName: String, cachedBytecode: ByteArray?): ByteArray? {
                        entered.complete(Unit)
                        gate.await()
                        return null
                    }
                    override suspend fun openPage(pageId: String, sessionId: String) = Unit
                    override suspend fun render(sessionId: String) = "{}"
                    override suspend fun onAction(sessionId: String, seq: Long, actionId: String, value: String?, userGesture: Boolean): String? = "{}"
                    override suspend fun onBack(sessionId: String) = false
                    override suspend fun onLifecycle(sessionId: String, event: String) = Unit
                    override suspend fun executeTool(name: String, argsJson: String) = "{}"
                    override suspend fun onReminderElapsed(endsAtMs: Long) = Unit
                    override fun memoryUsageBytes() = 1024L
                    override fun close() {
                        closedOnRetire = true
                    }
                }
            }
        }
        val runtime = PluginJsRuntime(engine = engine, dispatcher = dispatcher)
        var loadFailure: Throwable? = null
        val loadJob = launch {
            loadFailure = runCatching {
                runtime.loadPlugin(rec, "export {}", "sha-retire") {
                    object : PluginJsHostBridge {
                        override fun hasCapability(capId: String) = capId == "cap.storage"
                        override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "ok"
                        override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
                    }
                }
            }.exceptionOrNull()
        }
        runCurrent()
        assertTrue(entered.isCompleted)
        assertNull(runtime.activeGeneration(rec.id))
        runtime.retirePlugin(rec.id)
        assertFalse(capturedBridge.hasCapability("cap.storage"))
        assertTrue(capturedBridge.invoke("cap.storage", "read", "{}", false).contains("plugin_retired"))
        gate.complete(Unit)
        loadJob.join()
        assertTrue(loadFailure is PluginJsFaultException)
        assertNull(runtime.activeGeneration(rec.id))
        assertTrue(closedOnRetire)
    }

    @Test
    fun flushPendingInvalidateNotifiesFaultOnPluginJsFaultException() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var failRender = false
        lateinit var sandbox: ScriptableSandbox
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(
                meta = meta,
                bridge = bridge,
                onRenderHandler = {
                    if (failRender) throw PluginJsFaultException("render_boom")
                    """{"type":"text","text":"ok"}"""
                },
            ).also { sandbox = it }
        }
        val runtime = PluginJsRuntime(
            engine = engine,
            limits = PluginJsLimits(invalidateCoalesceMs = 16L),
            dispatcher = dispatcher,
        )
        runtime.loadPlugin(jsRecord("top.dzhz.invfault"), "export {}", "sha-inv") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val faults = mutableListOf<String>()
        val session = runtime.openPageSession("top.dzhz.invfault", "main", onTreeJson = {}, onFault = { faults += it })
        session.start()

        failRender = true
        sandbox.bridge.onInvalidate(session.sessionId, 0L)
        advanceTimeBy(20L)
        runCurrent()

        assertEquals(listOf("render_boom"), faults)
    }

    @Test
    fun applyRenderSerializesOutOfOrderDelivery() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(meta = meta, bridge = bridge)
        }
        val runtime = PluginJsRuntime(engine = engine, dispatcher = dispatcher)
        runtime.loadPlugin(jsRecord("top.dzhz.publish"), "export {}", "sha-pub") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val events = mutableListOf<String>()
        lateinit var session: PluginJsPageSession
        session = runtime.openPageSession(
            "top.dzhz.publish",
            "main",
            onTreeJson = { tree ->
                events += "start:$tree"
                if (tree == "tree1") {
                    assertTrue(session.applyRender(2L, "tree2"))
                    assertTrue(session.applyRender(3L, "tree3"))
                    assertFalse(session.applyRender(2L, "tree2-stale"))
                }
                events += "end:$tree"
            },
        )
        session.start()
        events.clear()

        assertTrue(session.applyRender(1L, "tree1"))
        assertEquals(listOf("start:tree1", "end:tree1", "start:tree3", "end:tree3"), events)
        assertFalse(session.applyRender(2L, "tree2-late"))
        assertEquals(listOf("start:tree1", "end:tree1", "start:tree3", "end:tree3"), events)
    }

    @Test
    fun pluginV3SdkHelpersUseAlignedHostProtocolMethodsAndKeys() = runTest {
        data class Call(val capId: String, val method: String, val argsJson: String, val inUserGesture: Boolean)
        val calls = mutableListOf<Call>()
        val ctx = object : CrossPlatformPluginContext {
            override val pluginId = "top.dzhz.sdk"
            override val hostVersionCode = 120
            override val platform = "kmp"
            override val isDarkTheme = false
            override val primaryColor = 0
            override fun hasCapability(capId: String) = true
            override suspend fun invokeCapability(capId: String, method: String, argsJson: String, inUserGesture: Boolean): String {
                calls += Call(capId, method, argsJson, inUserGesture)
                return "{}"
            }
            override suspend fun readStorage(key: String): String? = null
            override suspend fun writeStorage(key: String, value: String) = true
            override suspend fun syncReminder(nextJson: String?, completedJson: String?, dismiss: Boolean) = true
            override suspend fun setFocusUntilMs(untilMs: Long?) = true
            override suspend fun schoolTool(name: String, argsJson: String) = "{}"
            override suspend fun currentUserProfile() = "{}"
            override suspend fun siteRequest(siteId: String, method: String, url: String, headersJson: String, body: String?) = "{}"
            override suspend fun openPackageFile(path: String): ByteArray? = null
            override fun toast(message: String) = Unit
            override fun log(message: String) = Unit
        }

        ctx.openHostPage("schedule")
        ctx.convertWebVpnUrl("https://ehall.xjtu.edu.cn/", decode = false)
        ctx.convertWebVpnUrl("https://webvpn.xjtu.edu.cn/abc", decode = true)
        ctx.pinyinFilter("gdsx", """["高等数学"]""")
        ctx.pinyinFilter("gdsx", "not-json")
        ctx.campusWalkingRoute("主楼A", "钱学森图书馆")

        assertEquals("cap.nav_page", calls[0].capId)
        assertEquals("open", calls[0].method)
        assertTrue(calls[0].inUserGesture)
        val navArgs = Json.parseToJsonElement(calls[0].argsJson).jsonObject
        assertEquals("schedule", navArgs.getValue("route").jsonPrimitive.content)
        assertEquals("schedule", navArgs.getValue("routeId").jsonPrimitive.content)

        assertEquals("cap.webvpn_url", calls[1].capId)
        assertEquals("encode", calls[1].method)
        assertEquals("cap.webvpn_url", calls[2].capId)
        assertEquals("decode", calls[2].method)

        assertEquals("cap.pinyin_search", calls[3].capId)
        assertEquals("searchRanked", calls[3].method)
        val pinyinArgs = Json.parseToJsonElement(calls[3].argsJson).jsonObject
        assertEquals("高等数学", pinyinArgs.getValue("items").jsonArray.single().jsonPrimitive.content)

        assertEquals("cap.pinyin_search", calls[4].capId)
        assertEquals("searchRanked", calls[4].method)
        val pinyinFallback = Json.parseToJsonElement(calls[4].argsJson).jsonObject
        assertEquals("not-json", pinyinFallback.getValue("itemsJson").jsonPrimitive.content)

        assertEquals("cap.campus_map", calls[5].capId)
        assertEquals("route", calls[5].method)
    }

    @Test
    fun overlappingInvalidateAndActionRendersDiscardStaleEpoch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val firstInvalidateStarted = CompletableDeferred<Unit>()
        val releaseFirstInvalidate = CompletableDeferred<Unit>()
        val actionStarted = CompletableDeferred<Unit>()
        val releaseAction = CompletableDeferred<Unit>()
        var renderAttempt = 0
        lateinit var sandbox: ScriptableSandbox

        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(
                meta = meta,
                bridge = bridge,
                onRenderHandler = {
                    when (++renderAttempt) {
                        1 -> """{"type":"text","text":"init"}"""
                        2 -> {
                            firstInvalidateStarted.complete(Unit)
                            releaseFirstInvalidate.await()
                            """{"type":"text","text":"stale-invalidate"}"""
                        }
                        3 -> """{"type":"text","text":"fresh-invalidate"}"""
                        else -> """{"type":"text","text":"fresh-after-action"}"""
                    }
                },
                onActionHandler = { _, _, _, _ ->
                    actionStarted.complete(Unit)
                    releaseAction.await()
                    """{"type":"text","text":"stale-action-return"}"""
                },
            ).also { sandbox = it }
        }
        val runtime = PluginJsRuntime(
            engine = engine,
            limits = PluginJsLimits(uiTimeoutMs = 5_000L, invalidateCoalesceMs = 16L),
            dispatcher = dispatcher,
        )
        runtime.loadPlugin(jsRecord("top.dzhz.epoch"), "export {}", "sha-epoch") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val trees = mutableListOf<String>()
        val session = runtime.openPageSession("top.dzhz.epoch", "main", onTreeJson = { trees += it })
        session.start()
        assertEquals(listOf("""{"type":"text","text":"init"}"""), trees)

        // Start overlapping invalidate render #1 (epoch 2, seq 0) and hold it in flight.
        sandbox.bridge.onInvalidate(session.sessionId, 0L)
        advanceTimeBy(20L)
        runCurrent()
        assertTrue(firstInvalidateStarted.isCompleted)

        // Trigger invalidate render #2 (epoch 3, seq 0) which finishes before #1.
        sandbox.bridge.onInvalidate(session.sessionId, 0L)
        advanceTimeBy(20L)
        runCurrent()
        assertTrue(trees.last().contains("fresh-invalidate"))

        // Releasing render #1 must NOT overwrite fresh-invalidate even though seq is identical.
        releaseFirstInvalidate.complete(Unit)
        runCurrent()
        assertTrue(trees.last().contains("fresh-invalidate"))
        assertFalse(trees.any { it.contains("stale-invalidate") })

        // Slow dispatchAction (seq 1, epoch 4) overtaken by invalidate (seq 1, epoch 5).
        val actionJob = launch { session.dispatchAction("slow", null) }
        runCurrent()
        assertTrue(actionStarted.isCompleted)
        sandbox.bridge.onInvalidate(session.sessionId, 1L)
        advanceTimeBy(20L)
        runCurrent()
        assertTrue(trees.last().contains("fresh-after-action"))

        releaseAction.complete(Unit)
        actionJob.join()
        assertTrue(trees.last().contains("fresh-after-action"))
        assertFalse(trees.any { it.contains("stale-action-return") })
    }

    @Test
    fun startWithOversizedTreeNotifiesFaultOnceAndDropsTree() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val maxBytes = 64
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(
                meta = meta,
                bridge = bridge,
                onRenderHandler = { "大".repeat(maxBytes / 3 + 1) },
            )
        }
        val runtime = PluginJsRuntime(
            engine = engine,
            limits = PluginJsLimits(maxTreeJsonBytes = maxBytes),
            dispatcher = dispatcher,
        )
        runtime.loadPlugin(jsRecord("top.dzhz.oversized-start"), "export {}", "sha-big-start") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val trees = mutableListOf<String>()
        val faults = mutableListOf<String>()
        val session = runtime.openPageSession(
            "top.dzhz.oversized-start",
            "main",
            onTreeJson = { trees += it },
            onFault = { faults += it },
        )

        session.start()
        assertTrue(trees.isEmpty())
        assertEquals(listOf("tree_too_large"), faults)

        // Subsequent oversized current renders must not notify a second time.
        assertFalse(session.applyRender(0L, "y".repeat(maxBytes + 1)))
        assertEquals(listOf("tree_too_large"), faults)
    }

    @Test
    fun staleOversizedRenderStaysSilentAndCurrentActionOversizedNotifiesOnce() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val maxBytes = 64
        lateinit var sandbox: ScriptableSandbox
        var nextRender = """{"type":"text","text":"ok"}"""
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(
                meta = meta,
                bridge = bridge,
                onRenderHandler = { nextRender },
                onActionHandler = { _, _, actionId, _ ->
                    if (actionId == "huge") "h".repeat(maxBytes + 1) else """{"type":"text","text":"small"}"""
                },
            ).also { sandbox = it }
        }
        val runtime = PluginJsRuntime(
            engine = engine,
            limits = PluginJsLimits(maxTreeJsonBytes = maxBytes, invalidateCoalesceMs = 16L),
            dispatcher = dispatcher,
        )
        runtime.loadPlugin(jsRecord("top.dzhz.oversized-stale"), "export {}", "sha-big-stale") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val faults = mutableListOf<String>()
        val trees = mutableListOf<String>()
        val session = runtime.openPageSession(
            "top.dzhz.oversized-stale",
            "main",
            onTreeJson = { trees += it },
            onFault = { faults += it },
        )
        session.start()
        session.dispatchAction("small", null)
        assertTrue(faults.isEmpty())
        val acceptedTrees = trees.toList()

        // Stale seq oversized render must stay silent.
        assertFalse(session.applyRender(0L, "z".repeat(maxBytes + 1)))
        assertTrue(faults.isEmpty())
        assertEquals(acceptedTrees, trees)

        // Current oversized invalidate render notifies once.
        nextRender = "i".repeat(maxBytes + 1)
        sandbox.bridge.onInvalidate(session.sessionId, 1L)
        advanceTimeBy(20L)
        runCurrent()
        assertEquals(listOf("tree_too_large"), faults)
        assertEquals(acceptedTrees, trees)

        // Subsequent oversized action result does not duplicate notification.
        session.dispatchAction("huge", null)
        assertEquals(listOf("tree_too_large"), faults)
        assertEquals(acceptedTrees, trees)

        nextRender = """{"type":"text","text":"ok"}"""
        val actionFaults = mutableListOf<String>()
        val fresh = runtime.openPageSession(
            "top.dzhz.oversized-stale",
            "main",
            onTreeJson = { trees += it },
            onFault = { actionFaults += it },
        )
        fresh.start()
        val beforeAction = trees.toList()
        fresh.dispatchAction("huge", null)
        assertEquals(listOf("tree_too_large"), actionFaults)
        assertEquals(beforeAction, trees)
    }

    @Test
    fun completionTimeoutPropagatesAndOnlyFullSuccessResetsTheBreaker() = runTest {
        val pluginId = "top.dzhz.completion"
        val limits = PluginJsLimits(uiTimeoutMs = 100L, invalidateCoalesceMs = 5L, maxConsecutiveTimeouts = 2)
        var slowRender = false
        lateinit var sandbox: ScriptableSandbox
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(meta: PluginJsMeta, limits: PluginJsLimits, bridge: PluginJsHostBridge) =
                ScriptableSandbox(
                    meta = meta,
                    bridge = bridge,
                    onRenderHandler = {
                        if (slowRender) delay(limits.uiTimeoutMs + 1)
                        "{}"
                    },
                    onActionHandler = { sessionId, seq, actionId, _ ->
                        slowRender = false
                        bridge.onInvalidate(sessionId, seq)
                        delay(limits.invalidateCoalesceMs + 1)
                        slowRender = actionId == "slow"
                        "{}"
                    },
                ).also { sandbox = it }
        }
        val runtime = PluginJsRuntime(engine, limits, dispatcher = StandardTestDispatcher(testScheduler))
        runtime.loadPlugin(jsRecord(pluginId), "export {}", "sha") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val faults = mutableListOf<String>()
        val session = runtime.openPageSession(pluginId, "main", onTreeJson = {}, onFault = { faults += it })
        session.start()
        // A background timeout contributes to the breaker without escaping the coalescing job.
        slowRender = true
        sandbox.bridge.onInvalidate(session.sessionId, 0L)
        advanceTimeBy(120L)
        assertTrue(faults.isEmpty())
        session.dispatchAction("fast", null)
        assertFailsWith<PluginJsTimeoutException> { session.dispatchAction("slow", null) }
        assertTrue(faults.isEmpty())
        session.dispatchAction("fast", null)
        assertFailsWith<PluginJsTimeoutException> { session.dispatchAction("slow", null) }
        assertTrue(faults.isEmpty())
        assertFailsWith<PluginJsTimeoutException> { session.dispatchAction("slow", null) }
        assertEquals(listOf("consecutive_timeouts:ui_render_timeout"), faults)
        assertNull(runtime.activeGeneration(pluginId))
    }

    @Test
    fun actionWithIntermediateInvalidatePublishesFinalCompletedState() = checkIntermediateInvalidate(false)

    @Test
    fun inFlightIntermediateInvalidateCannotOverwriteFinalState() = checkIntermediateInvalidate(true)

    private fun checkIntermediateInvalidate(holdIntermediate: Boolean) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val actionStarted = CompletableDeferred<Unit>()
        val releaseAction = CompletableDeferred<Unit>()
        val releaseIntermediate = CompletableDeferred<Unit>()
        var state = "idle"
        lateinit var sandbox: ScriptableSandbox
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(
                meta = meta,
                bridge = bridge,
                onRenderHandler = {
                    val snapshot = state
                    if (holdIntermediate && snapshot == "loading") releaseIntermediate.await()
                    """{"type":"text","text":"$snapshot"}"""
                },
                onActionHandler = { sessionId, seq, _, _ ->
                    state = "loading"
                    bridge.onInvalidate(sessionId, seq)
                    actionStarted.complete(Unit)
                    releaseAction.await()
                    state = "completed"
                    """{"type":"text","text":"completed"}"""
                },
            ).also { sandbox = it }
        }
        val runtime = PluginJsRuntime(
            engine = engine,
            limits = PluginJsLimits(uiTimeoutMs = 5_000L, invalidateCoalesceMs = 16L),
            dispatcher = dispatcher,
        )
        runtime.loadPlugin(jsRecord("top.dzhz.finalstate"), "export {}", "sha-final") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val trees = mutableListOf<String>()
        val session = runtime.openPageSession("top.dzhz.finalstate", "main", onTreeJson = { trees += it })
        session.start()
        assertTrue(trees.last().contains("idle"))

        val actionJob = launch { session.dispatchAction("submit", null) }
        runCurrent()
        assertTrue(actionStarted.isCompleted)

        // Intermediate invalidate fires past the 16ms coalesce window and advances renderEpoch.
        advanceTimeBy(20L)
        runCurrent()
        assertTrue(trees.last().contains(if (holdIntermediate) "idle" else "loading"))

        // Action finishes and returns "completed" with its original epoch; runtime refreshes current state.
        releaseAction.complete(Unit)
        actionJob.join()
        releaseIntermediate.complete(Unit)
        runCurrent()
        assertEquals(!holdIntermediate, trees.any { it.contains("loading") })
        assertTrue(trees.last().contains("completed"))
        assertTrue(sandbox.renderCalls >= 3)
    }

    @Test
    fun lifecycleEventsBeforeStartAreBufferedAndReplayedInOrder() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val openGate = CompletableDeferred<Unit>()
        val openStarted = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = object : PluginJsSandboxInstance {
                override suspend fun evaluateModule(source: String, entryName: String, cachedBytecode: ByteArray?) = null
                override suspend fun openPage(pageId: String, sessionId: String) {
                    events += "openPage"
                    openStarted.complete(Unit)
                    openGate.await()
                }
                override suspend fun render(sessionId: String): String {
                    events += "render"
                    return """{"type":"text","text":"ok"}"""
                }
                override suspend fun onAction(sessionId: String, seq: Long, actionId: String, value: String?, userGesture: Boolean) = null
                override suspend fun onBack(sessionId: String) = false
                override suspend fun onLifecycle(sessionId: String, event: String) {
                    events += "lifecycle:$event"
                }
                override suspend fun executeTool(name: String, argsJson: String) = "{}"
                override suspend fun onReminderElapsed(endsAtMs: Long) = Unit
                override fun memoryUsageBytes() = 1024L
                override fun close() = Unit
            }
        }
        val runtime = PluginJsRuntime(engine = engine, limits = PluginJsLimits(uiTimeoutMs = 2_000L), dispatcher = dispatcher)
        runtime.loadPlugin(jsRecord("top.dzhz.lifecycle"), "export {}", "sha1") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val session = runtime.openPageSession("top.dzhz.lifecycle", "main", onTreeJson = {})

        // Fire lifecycle events BEFORE start() runs.
        session.onLifecycle("start")
        session.onLifecycle("resume")
        assertTrue(events.isEmpty())

        val startJob = launch { session.start() }
        runCurrent()
        assertTrue(openStarted.isCompleted)
        // Fire another event while start() is suspended inside openPage.
        session.onLifecycle("pause")
        assertEquals(listOf("openPage"), events)

        openGate.complete(Unit)
        startJob.join()
        assertEquals(
            listOf("openPage", "render", "lifecycle:start", "lifecycle:resume", "lifecycle:pause"),
            events,
        )
    }

    @Test
    fun lifecycleEventsDuringReplayPreserveFifoOrder() = checkLifecycleReplay {}

    @Test
    fun replayContinuesAfterLifecycleCallbackThrows() = checkLifecycleReplay {
        error("lifecycle callback failed")
    }

    @Test
    fun replayContinuesAfterLifecycleCallbackTimeout() = checkLifecycleReplay {
        delay(2_100L)
    }

    @Test
    fun cancelledLifecycleReplayClosesSession() = checkLifecycleReplay(expectCancellation = true) {
        throw CancellationException("lifecycle callback cancelled")
    }

    private fun checkLifecycleReplay(
        expectCancellation: Boolean = false,
        afterStart: suspend () -> Unit,
    ) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val openGate = CompletableDeferred<Unit>()
        val replayStarted = CompletableDeferred<Unit>()
        val replayGate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = object : PluginJsSandboxInstance {
                override suspend fun evaluateModule(source: String, entryName: String, cachedBytecode: ByteArray?) = null
                override suspend fun openPage(pageId: String, sessionId: String) {
                    events += "openPage"
                    openGate.await()
                }
                override suspend fun render(sessionId: String): String {
                    events += "render"
                    return """{"type":"text","text":"ok"}"""
                }
                override suspend fun onAction(sessionId: String, seq: Long, actionId: String, value: String?, userGesture: Boolean) = null
                override suspend fun onBack(sessionId: String) = false
                override suspend fun onLifecycle(sessionId: String, event: String) {
                    events += "lifecycle:$event"
                    if (event == "start") {
                        replayStarted.complete(Unit)
                        replayGate.await()
                        afterStart()
                    }
                }
                override suspend fun executeTool(name: String, argsJson: String) = "{}"
                override suspend fun onReminderElapsed(endsAtMs: Long) = Unit
                override fun memoryUsageBytes() = 1024L
                override fun close() = Unit
            }
        }
        val runtime = PluginJsRuntime(engine = engine, limits = PluginJsLimits(uiTimeoutMs = 2_000L), dispatcher = dispatcher)
        runtime.loadPlugin(jsRecord("top.dzhz.replay-order"), "export {}", "sha1") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }
        val session = runtime.openPageSession("top.dzhz.replay-order", "main", onTreeJson = {})

        session.onLifecycle("start")
        val startJob = launch { session.start() }
        runCurrent()
        openGate.complete(Unit)
        runCurrent()
        assertTrue(replayStarted.isCompleted)

        // Fire concurrent events during the REPLAYING handoff window.
        val pauseJob = launch { session.onLifecycle("pause") }
        val resumeJob = launch { session.onLifecycle("resume") }
        runCurrent()
        // Neither event may overtake the in-flight replayed "start" event.
        assertEquals(listOf("openPage", "render", "lifecycle:start"), events)

        replayGate.complete(Unit)
        startJob.join()
        pauseJob.join()
        resumeJob.join()
        session.onLifecycle("stop")
        if (expectCancellation) {
            assertTrue(startJob.isCancelled)
            runCurrent()
            assertFalse(session.applyRender(1L, "{}"))
            assertEquals(listOf("openPage", "render", "lifecycle:start", "lifecycle:destroy"), events)
            return@runTest
        }
        assertFalse(startJob.isCancelled)
        assertEquals(
            listOf("openPage", "render", "lifecycle:start", "lifecycle:pause", "lifecycle:resume", "lifecycle:stop"),
            events,
        )
    }

    @Test
    fun ensurePluginLoadedCoalescesConcurrentCallersSingleFlight() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val loadGate = CompletableDeferred<Unit>()
        val loadStarted = CompletableDeferred<Unit>()
        var loadInvocations = 0
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(meta = meta, bridge = bridge)
        }
        val runtime = PluginJsRuntime(engine = engine, dispatcher = dispatcher)
        val record = jsRecord("top.dzhz.singleflight")
        val loader: suspend () -> Long = {
            loadInvocations++
            loadStarted.complete(Unit)
            loadGate.await()
            runtime.loadPlugin(record, "export {}", "sha-sf") {
                object : PluginJsHostBridge {
                    override fun hasCapability(capId: String) = false
                    override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                    override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
                }
            }
        }

        val results = mutableListOf<Long>()
        val j1 = launch { results += runtime.ensurePluginLoaded(record.id, loader = loader) }
        val j2 = launch { results += runtime.ensurePluginLoaded(record.id, loader = loader) }
        val j3 = launch { results += runtime.ensurePluginLoaded(record.id, loader = loader) }
        runCurrent()
        assertTrue(loadStarted.isCompleted)
        assertEquals(1, loadInvocations)

        loadGate.complete(Unit)
        j1.join()
        j2.join()
        j3.join()
        assertEquals(1, loadInvocations)
        assertEquals(3, results.size)
        assertEquals(1, results.distinct().size)
    }

    @Test
    fun cancellingFirstLoaderDoesNotCancelConcurrentWaiter() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val firstStarted = CompletableDeferred<Unit>()
        val firstGate = CompletableDeferred<Unit>()
        var loadInvocations = 0
        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance = ScriptableSandbox(meta = meta, bridge = bridge)
        }
        val runtime = PluginJsRuntime(engine = engine, dispatcher = dispatcher)
        val record = jsRecord("top.dzhz.cancelretry")
        val loader: suspend () -> Long = {
            val attempt = ++loadInvocations
            if (attempt == 1) {
                firstStarted.complete(Unit)
                firstGate.await()
            }
            runtime.loadPlugin(record, "export {}", "sha-cr-$attempt") {
                object : PluginJsHostBridge {
                    override fun hasCapability(capId: String) = false
                    override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                    override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
                }
            }
        }

        var waiterResult: Long? = null
        var waiterFailure: Throwable? = null
        val j1 = launch { runtime.ensurePluginLoaded(record.id, loader = loader) }
        val j2 = launch {
            try {
                waiterResult = runtime.ensurePluginLoaded(record.id, loader = loader)
            } catch (t: Throwable) {
                waiterFailure = t
            }
        }
        runCurrent()
        assertTrue(firstStarted.isCompleted)
        assertEquals(1, loadInvocations)

        j1.cancel()
        j1.join()
        j2.join()
        assertNull(waiterFailure)
        assertEquals(2, loadInvocations)
        assertTrue((waiterResult ?: 0L) > 0L)
    }
}
