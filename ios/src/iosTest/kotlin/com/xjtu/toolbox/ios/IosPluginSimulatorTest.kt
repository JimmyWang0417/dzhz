package com.xjtu.toolbox.ios

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.plugin.ArtifactSelectionResult
import com.xjtu.toolbox.plugin.IosJscPluginJsEngine
import com.xjtu.toolbox.plugin.MarketArtifact
import com.xjtu.toolbox.plugin.MarketArtifactSelector
import com.xjtu.toolbox.plugin.MarketEntry
import com.xjtu.toolbox.plugin.PluginCapabilityCall
import com.xjtu.toolbox.plugin.PluginCapabilityGrant
import com.xjtu.toolbox.plugin.PluginJsHostBridge
import com.xjtu.toolbox.plugin.PluginJsLimits
import com.xjtu.toolbox.plugin.PluginJsMeta
import com.xjtu.toolbox.plugin.PluginJsRuntime
import com.xjtu.toolbox.plugin.PluginJsTimeoutException
import com.xjtu.toolbox.plugin.PluginManifest
import com.xjtu.toolbox.plugin.PluginPageManifest
import com.xjtu.toolbox.plugin.PluginPlatform
import com.xjtu.toolbox.plugin.PluginPlatformDelegates
import com.xjtu.toolbox.plugin.PluginRecord
import com.xjtu.toolbox.plugin.PluginRepoAdapters
import com.xjtu.toolbox.plugin.PluginRepoUrlParser
import com.xjtu.toolbox.plugin.PluginSharedCapabilityHost
import com.xjtu.toolbox.plugin.RepoApiProtocol
import com.xjtu.toolbox.plugin.RepoForge
import com.xjtu.toolbox.plugin.ScreenUxState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

class IosPluginSimulatorTest {
    @Test
    fun classicHomeEditsKeepUnavailablePluginPinsUntilTheirExplicitRemoval() {
        val page = AppRoute.Plugin("plugin.study", "overview")
        val web = AppRoute.PluginWeb("plugin.news")
        val card = AppRoute.CampusCard
        val library = AppRoute.Library
        val saved = listOf(card.id, page.id, library.id, web.id)
        val edit = mergeIosHomePins(saved, listOf(card, library), listOf(library, card))
        assertEquals(listOf(library.id, page.id, card.id, web.id), edit.ids)
        assertTrue(edit.removedIds.isEmpty())

        val afterRemoval = mergeIosHomePins(edit.ids, listOf(library, page, card), listOf(card))
        assertEquals(listOf(card.id, web.id), afterRemoval.ids)
        assertEquals(setOf(library.id, page.id), afterRemoval.removedIds)
    }

    @Test
    fun emptyHomeEditPreservesOnlyHiddenPluginEntriesOnce() {
        val page = AppRoute.Plugin("plugin.study", "overview")
        val hidden = listOf(page.id, page.id, AppRoute.Plugins.id, "unknown")
        val edit = mergeIosHomePins(hidden, emptyList(), emptyList())
        assertEquals(listOf(page.id), edit.ids)
        assertTrue(edit.removedIds.isEmpty())
        assertEquals(listOf(page.id), mergeIosHomePins(edit.ids, emptyList(), listOf(page)).ids)
        assertTrue(mergeIosHomePins(edit.ids, listOf(page), emptyList()).ids.isEmpty())
    }

    @Test
    fun queuedScreenUpdateCannotRestoreReleasedLeaseOrOverwriteNewBrightness() {
        val queued = ArrayDeque<() -> Unit>()
        var onMain = false
        var applied = ScreenUxState()
        val leases = IosPluginScreenUpdates(
            postToMain = { block -> if (onMain) block() else queued.addLast(block) },
            applyState = { applied = it },
        ).leases

        leases.acquireOrUpdate("demo", "first", keepScreenOn = true, brightness = 0.9f)
        onMain = true
        leases.releasePlugin("demo")
        queued.removeFirst().invoke()
        assertEquals(ScreenUxState(), applied)

        onMain = false
        leases.acquireOrUpdate("demo", "second", keepScreenOn = true, brightness = 0.7f)
        onMain = true
        leases.releaseSession("demo", "second")
        leases.acquireOrUpdate("other", "active", brightness = 0.3f)
        queued.removeFirst().invoke()
        assertEquals(ScreenUxState(brightness = 0.3f), applied)
        assertTrue(queued.isEmpty())
    }

    @Test
    fun disposingHostRejectsInFlightAndFutureLoadsEvenAfterALateEnable() {
        val lifecycle = IosPluginLifecycle()
        val readingArchive = assertNotNull(lifecycle.activeEpoch("demo"))
        lifecycle.dispose()
        assertNull(lifecycle.activeEpoch("demo"))
        assertFalse(lifecycle.registerIfCurrent("demo", readingArchive) { error("late grant") })

        lifecycle.enable("demo")
        assertNull(lifecycle.activeEpoch("demo"))
        assertFalse(lifecycle.registerIfCurrent("demo", readingArchive) { error("host reopened") })
        assertNull(lifecycle.activeEpoch("another"))
        assertNotNull(IosPluginLifecycle().activeEpoch("demo"))
    }

    @Test
    fun updatingAnArchiveRejectsOldLoadsEvenAfterTheNewConsentIsPublished() {
        val lifecycle = IosPluginLifecycle()
        val old = assertNotNull(lifecycle.activeEpoch("demo"))
        lifecycle.invalidate("demo")
        assertNull(lifecycle.activeEpoch("demo"))
        assertFalse(lifecycle.registerIfCurrent("demo", old) { error("unexpected old grant") })
        lifecycle.enable("demo")
        val updated = assertNotNull(lifecycle.activeEpoch("demo"))
        assertTrue(updated > old)
        assertFalse(lifecycle.registerIfCurrent("demo", old) { error("stale load was authorized") })
        var registered = false
        assertTrue(lifecycle.registerIfCurrent("demo", updated) { registered = true })
        assertTrue(registered)
    }

    @Test
    fun reinstallingAnEnabledArchiveClearsOnlyItsOwnUninstallMarker() {
        val lifecycle = IosPluginLifecycle()
        val first = assertNotNull(lifecycle.activeEpoch("demo"))
        lifecycle.invalidate("other")
        lifecycle.invalidate("demo")
        assertNull(lifecycle.activeEpoch("demo"))
        lifecycle.invalidate("demo")
        lifecycle.enable("demo")
        assertTrue(assertNotNull(lifecycle.activeEpoch("demo")) > first)
        assertNull(lifecycle.activeEpoch("other"))
        assertFalse(lifecycle.registerIfCurrent("demo", first) { error("stale installation") })
    }

    private fun jsRecord(id: String): PluginRecord = PluginRecord(
        id = id,
        versionCode = 1,
        versionName = "1.0.0",
        enabled = true,
        manifest = PluginManifest(
            id = id,
            name = "JSC Demo",
            type = "js",
            version = "1.0.0",
            versionCode = 1,
            pages = listOf(
                PluginPageManifest("search", "Search"),
                PluginPageManifest("pomodoro", "Pomodoro"),
            ),
            jsEntry = "plugin.mjs",
            jsRuntime = "js-v1",
            requiredCapabilities = listOf("cap.storage", "cap.reminder"),
            optionalCapabilities = listOf("cap.focus_quiet"),
        ),
        grantedCapabilities = listOf("cap.storage", "cap.reminder"),
        deniedCapabilities = listOf("cap.focus_quiet"),
    )

    @Test
    fun realJscInterruptsPureLoopsAndReleasesTheSameQueue() = runTest(timeout = 20.seconds) {
        withContext(Dispatchers.Default) {
            val instance = testJscInstance(uiTimeoutMs = 1_000L)
            try {
                instance.evaluateModule(
                    """
                    let entered = false;
                    export function onAction() { entered = true; while (true) {} }
                    export function render() { return entered ? "ready" : "not started"; }
                    """.trimIndent(),
                    "loop.mjs",
                )
                assertTrue(instance.memoryUsageBytes() > 0)
                withTimeout(5.seconds) {
                    assertFailsWith<PluginJsTimeoutException> {
                        instance.onAction("session", 1L, "spin", null)
                    }
                    assertEquals("ready", instance.render("session"))
                }
            } finally {
                instance.close()
            }
            // The engine zeroes its tracked bytes only after releasing the JSC context on its queue.
            withTimeout(5.seconds) {
                while (instance.memoryUsageBytes() != 0L) delay(10L)
            }
        }
    }

    @Test
    fun cancellationBeforeDispatchSkipsTheQueuedPluginAction() = runTest(timeout = 20.seconds) {
        withContext(Dispatchers.Default) {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val instance = testJscInstance(uiTimeoutMs = 10_000L) {
                entered.complete(Unit)
                // Hold the serial JS queue until the second action is cancelled.
                runBlocking { withTimeoutOrNull(5.seconds) { release.await() } != null }
            }
            try {
                instance.evaluateModule(
                    """
                    let changed = false;
                    export function onAction(session, seq, action) {
                      if (action === "hold") { changed = !__host_has_capability("test"); }
                      else { changed = true; }
                    }
                    export function render() { return changed ? "changed" : "unchanged"; }
                    """.trimIndent(),
                    "queued.mjs",
                )
                val first = async(start = CoroutineStart.UNDISPATCHED) {
                    instance.onAction("session", 1L, "hold", null)
                }
                withTimeout(5.seconds) { entered.await() }
                val queued = async(start = CoroutineStart.UNDISPATCHED) {
                    instance.onAction("session", 2L, "mutate", null)
                }
                queued.cancelAndJoin()
                release.complete(Unit)
                first.await()
                assertEquals("unchanged", instance.render("session"))
            } finally {
                release.complete(Unit)
                instance.close()
            }
        }
    }

    @Test
    fun successfulActionDeliversSlowResponseWithoutRestoringGesture() = verifySlowResponse(awaitSaved = false)

    @Test
    fun actionCompletedFromSavedPromiseStillDeliversItsOwnSlowResponse() = verifySlowResponse(awaitSaved = true)

    private fun verifySlowResponse(awaitSaved: Boolean) = runTest(timeout = 20.seconds) {
        withContext(Dispatchers.Default) {
            val actionStarted = CompletableDeferred<Unit>()
            val allowResponse = CompletableDeferred<Unit>()
            val firstGesture = CompletableDeferred<Boolean>()
            val nextGesture = CompletableDeferred<Boolean>()
            val invalidated = CompletableDeferred<Pair<String, Long>>()
            val instance = testJscInstance(
                uiTimeoutMs = 500L,
                invokeHost = { method, gesture ->
                    when (method) {
                        "open" -> {
                            actionStarted.await()
                            "opened"
                        }
                        "read" -> {
                            firstGesture.complete(gesture)
                            actionStarted.complete(Unit)
                            allowResponse.await()
                            "loaded"
                        }
                        else -> {
                            nextGesture.complete(gesture)
                            "ok"
                        }
                    }
                },
                invalidate = { session, seq -> invalidated.complete(session to seq) },
            )
            try {
                instance.evaluateModule(
                    """
                    let state = "loading";
                    let saved;
                    export function openPage() {
                      saved = __host_invoke("test", "open", "{}");
                    }
                    export function onAction(session, seq) {
                      __host_invoke("test", "read", "{}").then(function(result) {
                        state = result;
                        __host_invoke("test", "followup", "{}");
                        __host_invalidate(session, seq);
                      });
                      return saved ? saved.then(function() { return null; }) : null;
                    }
                    export function render() { return state; }
                    """.trimIndent(),
                    "late.mjs",
                )
                withTimeout(5.seconds) {
                    if (awaitSaved) instance.openPage("page", "late")
                    assertNull(instance.onAction("late", 7L, "load", null))
                    assertTrue(firstGesture.await())
                    delay(650L)
                    allowResponse.complete(Unit)
                    assertEquals("late" to 7L, invalidated.await())
                    assertFalse(nextGesture.await())
                    assertEquals("loaded", instance.render("late"))
                }
            } finally {
                instance.close()
            }
        }
    }

    @Test
    fun awaitingActionStillTimesOutBeforeItsSlowResponse() = runTest(timeout = 20.seconds) {
        withContext(Dispatchers.Default) {
            val instance = testJscInstance(
                uiTimeoutMs = 200L,
                invokeHost = { _, _ ->
                    delay(350L)
                    "too late"
                },
            )
            try {
                instance.evaluateModule(
                    """
                    let state = "unchanged";
                    export async function onAction() {
                      state = await __host_invoke("test", "read", "{}");
                    }
                    export function render() { return state; }
                    """.trimIndent(),
                    "await.mjs",
                )
                withTimeout(5.seconds) {
                    assertFailsWith<PluginJsTimeoutException> {
                        instance.onAction("waiting", 1L, "load", null)
                    }
                    assertEquals("unchanged", instance.render("waiting"))
                }
            } finally {
                instance.close()
            }
        }
    }

    private fun testJscInstance(
        uiTimeoutMs: Long,
        invokeHost: suspend (String, Boolean) -> String = { _, _ -> error("Unexpected host invocation") },
        invalidate: (String, Long) -> Unit = { _, _ -> },
        hasCap: () -> Boolean = { false },
    ) =
        IosJscPluginJsEngine().createInstance(
            meta = PluginJsMeta("test.budget", 1, 120, "ios", false, 0),
            limits = PluginJsLimits(uiTimeoutMs = uiTimeoutMs),
            bridge = object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = hasCap()
                override suspend fun invoke(
                    capId: String,
                    method: String,
                    argsJson: String,
                    inUserGesture: Boolean,
                ): String = invokeHost(method, inUserGesture)
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = invalidate(sessionId, appliedSeq)
            },
        )

    @Test
    fun realJscEngineRunsTemplateSearchPomodoroDegradationAndDisableInvalidation() = runTest(timeout = 10.seconds) {
        val storage = mutableMapOf<String, String>()
        val syncedReminders = mutableListOf<String>()
        val pluginSource = """
            let query = "";
            let timerState = "idle";
            let lastSeq = 0;
            let quietDegraded = false;

            export function openPage(pageId, sessionId) {}

            export function render(sessionId) {
              const hasProcess = typeof process !== "undefined";
              const hasFetch = typeof fetch !== "undefined";
              const hasRequire = typeof require !== "undefined";
              const hasWindow = typeof window !== "undefined";
              return JSON.stringify({
                type: "column",
                query,
                timerState,
                lastSeq,
                quietDegraded,
                isolated: !hasProcess && !hasFetch && !hasRequire && !hasWindow,
                pluginId: __host_meta.pluginId,
                platform: __host_meta.platform
              });
            }

            export async function onAction(sessionId, seq, actionId, value) {
              lastSeq = seq;
              if (actionId === "search") {
                query = value || "";
              } else if (actionId === "start_pomodoro") {
                timerState = "pomo:25:00";
                await __host_invoke("cap.storage", "write", JSON.stringify({ key: "pomo", value: timerState }));
                if (__host_has_capability("cap.reminder")) {
                  await __host_invoke("cap.reminder", "sync", JSON.stringify({ endsAtMs: 1500000 }));
                }
                if (!__host_has_capability("cap.focus_quiet")) {
                  quietDegraded = true;
                }
              } else if (actionId === "load_pomodoro") {
                const raw = await __host_invoke("cap.storage", "read", JSON.stringify({ key: "pomo" }));
                timerState = raw || "empty";
              }
              return render(sessionId);
            }

            export function executeTool(name, argsJson) {
              return JSON.stringify({ tool: name, echo: JSON.parse(argsJson).q });
            }
        """.trimIndent()

        val runtime = PluginJsRuntime(
            engine = IosJscPluginJsEngine(),
            limits = PluginJsLimits(uiTimeoutMs = 500L, asyncTimeoutMs = 5_000L),
            dispatcher = Dispatchers.Default,
            hostVersionCode = 120,
            platform = "ios",
        )
        val rec = jsRecord("top.dzhz.jscdemo")
        val rendered = mutableListOf<String>()
        try {
            val generation = runtime.loadPlugin(rec, pluginSource, "sha-jsc-demo") {
                object : PluginJsHostBridge {
                    override fun hasCapability(capId: String) = capId == "cap.storage" || capId == "cap.reminder"

                    override suspend fun invoke(
                        capId: String,
                        method: String,
                        argsJson: String,
                        inUserGesture: Boolean,
                    ): String {
                        val obj = Json.parseToJsonElement(argsJson).jsonObject
                        return when (capId) {
                            "cap.storage" -> {
                                val key = obj["key"]!!.jsonPrimitive.content
                                if (method == "write") {
                                    storage[key] = obj["value"]!!.jsonPrimitive.content
                                    "ok"
                                } else {
                                    storage[key].orEmpty()
                                }
                            }
                            "cap.reminder" -> {
                                syncedReminders += argsJson
                                "ok"
                            }
                            else -> """{"ok":false,"error":"permission_denied"}"""
                        }
                    }

                    override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
                }
            }
            assertEquals(generation, runtime.activeGeneration(rec.id))

            val session = runtime.openPageSession(rec.id, "search", onTreeJson = { rendered += it })
            session.start()

            val initial = Json.parseToJsonElement(rendered.last()).jsonObject
            assertTrue(initial["isolated"]!!.jsonPrimitive.boolean)
            assertEquals("top.dzhz.jscdemo", initial["pluginId"]!!.jsonPrimitive.content)
            assertEquals("ios", initial["platform"]!!.jsonPrimitive.content)

            session.dispatchAction("search", "高等数学")
            assertEquals("高等数学", Json.parseToJsonElement(rendered.last()).jsonObject["query"]!!.jsonPrimitive.content)

            session.dispatchAction("search", "线性代数")
            val searchJson = Json.parseToJsonElement(rendered.last()).jsonObject
            assertEquals("线性代数", searchJson["query"]!!.jsonPrimitive.content)
            assertEquals(2L, searchJson["lastSeq"]!!.jsonPrimitive.long)

            // Stale out-of-order seq must be dropped without overwriting newer render state.
            assertFalse(session.applyRender(1L, """{"type":"column","query":"stale"}"""))
            assertEquals("线性代数", Json.parseToJsonElement(rendered.last()).jsonObject["query"]!!.jsonPrimitive.content)

            // Pomodoro writes storage, syncs reminder, and gracefully degrades denied optional cap.focus_quiet.
            session.dispatchAction("start_pomodoro", null)
            assertEquals("pomo:25:00", storage["pomo"])
            assertEquals(1, syncedReminders.size)
            val pomoJson = Json.parseToJsonElement(rendered.last()).jsonObject
            assertTrue(pomoJson["quietDegraded"]!!.jsonPrimitive.boolean)

            session.dispatchAction("load_pomodoro", null)
            assertEquals("pomo:25:00", Json.parseToJsonElement(rendered.last()).jsonObject["timerState"]!!.jsonPrimitive.content)

            val toolOut = runtime.executeTool(rec.id, "search", """{"q":"高等数学"}""")
            assertEquals("高等数学", Json.parseToJsonElement(toolOut).jsonObject["echo"]!!.jsonPrimitive.content)

            // Disabling the plugin retires its generation and blocks subsequent renders.
            runtime.retirePlugin(rec.id, uninstall = false)
            assertNull(runtime.activeGeneration(rec.id))
            assertFalse(session.applyRender(99L, """{"type":"column","query":"after-disable"}"""))
        } finally {
            runtime.retirePlugin(rec.id, uninstall = true)
        }
    }

    @Test
    fun iosCapabilityHostRoutesMapPinyinAndWebVpnWithProductionCapabilities() = runTest {
        val supportedIds = iosPluginHostEnvironment(120).supportedCapabilities
        assertTrue("cap.campus_map" in supportedIds)
        assertTrue("cap.pinyin_search" in supportedIds)
        assertTrue("cap.webvpn_url" in supportedIds)
        assertTrue("cap.term_stats" in supportedIds)
        assertTrue("cap.ywtb_portal" in supportedIds)
        assertFalse("cap.cas_site" in supportedIds)

        val host = PluginSharedCapabilityHost(
            delegates = PluginPlatformDelegates(
                platform = PluginPlatform.IOS,
                hostVersion = 120,
                supportedCapabilitiesOverride = supportedIds,
            ),
        )
        val pluginId = "top.dzhz.captest"
        val grant = PluginCapabilityGrant(
            pluginId = pluginId,
            versionCode = 1,
            generation = 1L,
            requiredCapabilities = setOf("cap.campus_map", "cap.pinyin_search", "cap.webvpn_url"),
            optionalCapabilities = emptySet(),
            grantedCapabilities = setOf("cap.campus_map", "cap.pinyin_search", "cap.webvpn_url"),
            deniedCapabilities = emptySet(),
        )
        host.registerPlugin(grant)
        val call = PluginCapabilityCall(pluginId = pluginId, versionCode = 1, generation = 1L)

        val routeJson = Json.parseToJsonElement(
            host.invoke(call, "cap.campus_map", "route", """{"from":"主楼A","to":"钱学森图书馆"}"""),
        ).jsonObject
        assertTrue(routeJson["ok"]!!.jsonPrimitive.boolean)
        assertTrue(routeJson["distanceMeters"]!!.jsonPrimitive.int > 0)

        val pinyinJson = Json.parseToJsonElement(
            host.invoke(call, "cap.pinyin_search", "match", """{"text":"成绩查询","query":"cjcx"}"""),
        ).jsonObject
        assertTrue(pinyinJson["ok"]!!.jsonPrimitive.boolean)
        assertTrue(pinyinJson["matched"]!!.jsonPrimitive.boolean)

        val originalUrl = "https://ehall.xjtu.edu.cn/new/index.html?a=1"
        val encodedJson = Json.parseToJsonElement(
            host.invoke(call, "cap.webvpn_url", "encode", """{"url":"$originalUrl"}"""),
        ).jsonObject
        val encodedUrl = encodedJson["url"]!!.jsonPrimitive.content
        assertTrue(encodedUrl.startsWith("https://webvpn.xjtu.edu.cn/"))

        val decodedJson = Json.parseToJsonElement(
            host.invoke(call, "cap.webvpn_url", "decode", """{"url":"$encodedUrl"}"""),
        ).jsonObject
        assertEquals(originalUrl, decodedJson["url"]!!.jsonPrimitive.content)
    }

    @Test
    fun requiredConsentIsCheckedBeforeCommitActivationAndOnRestore() {
        val env = iosPluginHostEnvironment(120)
        val original = jsRecord("top.dzhz.consent")
        val manifest = original.manifest.copy(
            requiredCapabilities = listOf("cap.http", "cap.reminder", "core.ui", "cap.storage"),
            optionalCapabilities = listOf("cap.focus_quiet"),
        )
        val record = original.copy(manifest = manifest)
        val allowed = listOf("cap.http", "cap.reminder")
        manifest.requireIosConsent(allowed, listOf("cap.focus_quiet"))
        for (id in allowed) {
            assertFailsWith<IllegalArgumentException> { manifest.requireIosConsent(allowed - id, emptyList()) }
            assertFailsWith<IllegalArgumentException> { manifest.requireIosConsent(allowed, listOf(id)) }
        }
        val raw = """{"versionCode":1,"granted":["cap.http","cap.reminder"]}"""
        assertTrue(env.applyIosConsent(record, raw).enabled)
        assertFalse(env.applyIosConsent(record.copy(enabled = false), raw).enabled)
        assertFalse(env.applyIosConsent(record, null).enabled)
        assertFalse(env.applyIosConsent(record, """{"versionCode":1,"granted":["cap.http"]}""").enabled)
    }

    @Test
    fun iosFiltersPersistedAndIncomingGrantsByRuntimeWithoutLosingJsConsent() {
        val env = iosPluginHostEnvironment(120)
        val stale = listOf("cap.storage", "cap.file_pick", "cap.cas_site", "cap.back_handler", "cap.storage")
        val js = jsRecord("top.dzhz.consent").copy(grantedCapabilities = stale)
        val raw = """{"versionCode":1,"granted":["cap.reminder","cap.file_pick"],"denied":["cap.http"],"updateSource":"market"}"""
        val restored = env.applyIosConsent(js, raw)
        assertEquals(listOf("cap.reminder"), restored.grantedCapabilities)
        assertEquals(listOf("cap.http"), restored.deniedCapabilities)
        assertEquals("market", restored.updateSource)

        val validJs = listOf("cap.storage", "cap.back_handler")
        assertEquals(validJs, env.iosGrants(js.manifest, stale))
        for (fallback in listOf(null, "bad", """{"versionCode":2,"granted":["cap.reminder"]}""")) {
            assertEquals(validJs, env.applyIosConsent(js, fallback).grantedCapabilities)
        }
        for (type in listOf("web", "web-ui", "declarative")) {
            val nonJs = js.copy(manifest = js.manifest.copy(type = type, jsRuntime = ""))
            assertTrue(env.iosGrants(nonJs.manifest, stale).isEmpty())
            assertTrue(env.applyIosConsent(nonJs, raw).grantedCapabilities.isEmpty())
            assertTrue(env.applyIosConsent(nonJs, null).grantedCapabilities.isEmpty())
        }
    }

    @Test
    fun iosOnlyOffersBridgeCapabilitiesToJsInBothCatalogAndArchive() {
        val env = iosPluginHostEnvironment(120)
        val caps = listOf("cap.storage", "cap.back_handler")
        val manifest = PluginManifest(
            id = "top.dzhz.multi",
            name = "Multi",
            type = "js",
            versionCode = 1,
            jsRuntime = "js-v1",
            requiredCapabilities = caps,
        )
        val artifact = MarketArtifact(
            runtime = "js-v1",
            download = "https://example.com/plugin.zip",
            sha256 = "ab".repeat(32),
            requiredCapabilities = caps,
        )
        val entry = MarketEntry(manifest.id, manifest.name, "", false, "1.0.0", "XJTU")
        fun select(candidate: MarketArtifact) =
            MarketArtifactSelector.select(entry.copy(artifacts = listOf(candidate)), env)

        assertIs<ArtifactSelectionResult.Selected>(select(artifact))
        assertNull(env.iosUnsupportedManifestReason(manifest))
        assertNotNull(env.iosUnsupportedManifestReason(manifest.copy(jsRuntime = "web")))
        val unavailable = listOf(
            "cap.file_pick", "cap.cas_site", "cap.dzpz_read", "cap.iclassface_read", "cap.ebook_shelf", "cap.inbox_read",
        )
        for (id in unavailable) {
            val unsupported = listOf(id)
            val missing = assertIs<ArtifactSelectionResult.Incompatible>(
                select(artifact.copy(requiredCapabilities = unsupported)),
            )
            assertEquals("missing_capability", missing.reasonCode)
            assertEquals(missing.message, env.iosUnsupportedManifestReason(manifest.copy(requiredCapabilities = unsupported)))
            val optional = assertIs<ArtifactSelectionResult.Selected>(
                select(artifact.copy(optionalCapabilities = unsupported)),
            )
            assertEquals(unsupported, optional.degradedOptionalCapabilities)
            val optionalManifest = manifest.copy(optionalCapabilities = unsupported)
            assertNull(env.iosUnsupportedManifestReason(optionalManifest))
            assertTrue(env.iosGrants(optionalManifest, unsupported).isEmpty())
        }
        for (type in listOf("web", "web-ui", "declarative")) {
            val candidate = artifact.copy(runtime = type)
            val nonJs = manifest.copy(type = type, jsRuntime = "")
            val rejection = assertIs<ArtifactSelectionResult.Incompatible>(select(candidate))
            assertEquals("missing_capability", rejection.reasonCode)
            assertEquals(rejection.message, env.iosUnsupportedManifestReason(nonJs))

            val optional = candidate.copy(requiredCapabilities = emptyList(), optionalCapabilities = caps)
            val selected = assertIs<ArtifactSelectionResult.Selected>(select(optional))
            assertEquals(caps, selected.degradedOptionalCapabilities)
            val optionalManifest = nonJs.copy(requiredCapabilities = emptyList(), optionalCapabilities = caps)
            assertNull(env.iosUnsupportedManifestReason(optionalManifest))
        }
    }

    @Test
    fun iosSelectsJsV1NeverDexAndParsesAllFourGitForges() {
        val validSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val entry = MarketEntry(
            id = "top.dzhz.multi",
            name = "Multi Runtime",
            summary = "Selects js-v1 on iOS",
            isWeb = false,
            version = "1.0.0",
            author = "XJTU",
            versionCode = 1,
            artifacts = listOf(
                MarketArtifact(
                    platform = "android",
                    runtime = "dex",
                    download = "https://example.com/plugin-android.zip",
                    sha256 = validSha,
                ),
                MarketArtifact(
                    platform = "all",
                    runtime = "js-v1",
                    download = "https://example.com/plugin-js.zip",
                    sha256 = validSha,
                ),
            ),
        )
        val iosEnv = iosPluginHostEnvironment(120)
        val selected = assertIs<ArtifactSelectionResult.Selected>(MarketArtifactSelector.select(entry, iosEnv))
        assertEquals("js-v1", selected.artifact.runtime)

        val dexOnly = entry.copy(artifacts = listOf(entry.artifacts.first().copy(platform = "all")))
        assertIs<ArtifactSelectionResult.Incompatible>(MarketArtifactSelector.select(dexOnly, iosEnv))

        val gh = PluginRepoUrlParser.parse("https://github.com/xjtu-dzhz/dzhz-plugin-template/releases/tag/v1.0.0")
        assertEquals(RepoForge.GITHUB, gh.forge)
        assertEquals("xjtu-dzhz/dzhz-plugin-template", gh.projectPath)

        val gitee = PluginRepoUrlParser.parse("https://gitee.com/alice/my-plugin.git/")
        assertEquals(RepoForge.GITEE, gitee.forge)
        assertEquals("alice/my-plugin", gitee.projectPath)

        val gitcode = PluginRepoUrlParser.parse("https://gitcode.com/alice/my-plugin/tree/main/src")
        assertEquals(RepoForge.GITCODE, gitcode.forge)
        assertEquals("alice/my-plugin", gitcode.projectPath)

        val gitlab = PluginRepoUrlParser.parse("https://gitlab.com/xjtu/clubs/dzhz/pomodoro/-/releases/v1.0.0")
        assertEquals(RepoForge.GITLAB, gitlab.forge)
        assertEquals("xjtu/clubs/dzhz/pomodoro", gitlab.projectPath)
        assertEquals(
            "https://gitlab.com/api/v4/projects/xjtu%2Fclubs%2Fdzhz%2Fpomodoro/releases?per_page=15",
            PluginRepoAdapters.releasesApiUrl(gitlab),
        )

        val codeberg = PluginRepoUrlParser.parse("https://codeberg.org/dzhz/pomodoro")
        assertEquals(RepoForge.CODEBERG, codeberg.forge)
        assertEquals(RepoApiProtocol.GITEA_V1, codeberg.protocol)
        assertEquals("dzhz/pomodoro", codeberg.projectPath)

        val selfHostedGitLab = PluginRepoUrlParser.parse("https://git.xjtu.edu.cn/clubs/dzhz/pomodoro")
        assertEquals(RepoForge.CUSTOM_FORGE, selfHostedGitLab.forge)
        assertEquals(RepoApiProtocol.AUTO, selfHostedGitLab.protocol)
        assertEquals("clubs/dzhz/pomodoro", selfHostedGitLab.projectPath)
        assertEquals("git.xjtu.edu.cn", selfHostedGitLab.displayBadge)
        assertEquals(
            "https://git.xjtu.edu.cn/api/v4/projects/clubs%2Fdzhz%2Fpomodoro/releases?per_page=15",
            PluginRepoAdapters.candidateEndpoints(selfHostedGitLab).first().url,
        )

        val direct = PluginRepoUrlParser.parse("https://plugins.example.org/dzhz/dzhz.plugin-release.json")
        assertEquals(RepoForge.DIRECT_MANIFEST, direct.forge)
        assertEquals(RepoApiProtocol.DIRECT_MANIFEST, direct.protocol)
        assertEquals(
            "https://plugins.example.org/dzhz/dzhz.plugin-release.json",
            PluginRepoAdapters.releasesApiUrl(direct),
        )
    }
}
