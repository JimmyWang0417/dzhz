package com.xjtu.toolbox.plugin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalCoroutinesApi::class)
class JsPluginAgentToolsTest {
    private fun toolManifest(name: String = "echo"): PluginToolManifest = PluginToolManifest(
        name = name,
        definition = Json.parseToJsonElement(
            """
            {
              "type": "function",
              "function": {
                "name": "$name",
                "description": "Echo input",
                "parameters": {
                  "type": "object",
                  "required": ["text"],
                  "properties": { "text": { "type": "string" } },
                  "additionalProperties": false
                }
              }
            }
            """.trimIndent(),
        ).jsonObject,
    )

    private fun jsRecord(
        id: String = "plugin.demo",
        requiredCapabilities: List<String> = listOf("core.ui"),
        grantedCapabilities: List<String> = emptyList(),
        deniedCapabilities: List<String> = emptyList(),
        toolsEnabled: Boolean = true,
        enabled: Boolean = true,
    ): PluginRecord = PluginRecord(
        id = id,
        versionCode = 1,
        versionName = "1.0.0",
        enabled = enabled,
        toolsEnabled = toolsEnabled,
        grantedCapabilities = grantedCapabilities,
        deniedCapabilities = deniedCapabilities,
        manifest = PluginManifest(
            id = id,
            name = "Demo",
            type = "js",
            version = "1.0.0",
            versionCode = 1,
            apiVersion = 2,
            jsEntry = "plugin.mjs",
            jsRuntime = "js-v1",
            requiredCapabilities = requiredCapabilities,
            tools = listOf(toolManifest("echo")),
        ),
    )

    private fun fakeEngine(
        onTool: suspend (name: String, argsJson: String) -> String = { name, args -> "$name:$args" },
    ): PluginJsEngine = object : PluginJsEngine {
        override val name = "fake"
        override val version = "1.0"
        override fun createInstance(
            meta: PluginJsMeta,
            limits: PluginJsLimits,
            bridge: PluginJsHostBridge,
        ): PluginJsSandboxInstance = object : PluginJsSandboxInstance {
            override suspend fun evaluateModule(source: String, entryName: String, cachedBytecode: ByteArray?): ByteArray? = null
            override suspend fun openPage(pageId: String, sessionId: String) = Unit
            override suspend fun render(sessionId: String) = "{}"
            override suspend fun onAction(sessionId: String, seq: Long, actionId: String, value: String?, userGesture: Boolean): String? = "{}"
            override suspend fun onBack(sessionId: String) = false
            override suspend fun onLifecycle(sessionId: String, event: String) = Unit
            override suspend fun executeTool(name: String, argsJson: String): String = onTool(name, argsJson)
            override suspend fun onReminderElapsed(endsAtMs: Long) = Unit
            override fun memoryUsageBytes() = 1024L
            override fun close() = Unit
        }
    }

    @Test
    fun jsAgentToolsEnforcesCapabilitiesSchemaAndHandlesTimeout() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var toolShouldTimeout = false
        val runtime = PluginJsRuntime(
            engine = fakeEngine { name, args ->
                if (toolShouldTimeout) delay(500L)
                "$name:$args"
            },
            limits = PluginJsLimits(asyncTimeoutMs = 100L),
            dispatcher = dispatcher,
        )
        val allowed = jsRecord("plugin.allowed", requiredCapabilities = listOf("core.ui", "cap.storage"), grantedCapabilities = listOf("cap.storage"))
        val denied = jsRecord("plugin.denied", requiredCapabilities = listOf("cap.storage"), deniedCapabilities = listOf("cap.storage"))
        val ungranted = jsRecord("plugin.ungranted", requiredCapabilities = listOf("cap.storage"))
        val reserved = jsRecord("plugin.reserved", requiredCapabilities = listOf("host.credentials"), grantedCapabilities = listOf("host.credentials"))
        val records = listOf(allowed, denied, ungranted, reserved)

        runtime.loadPlugin(allowed, "export {}", "sha-1") {
            object : PluginJsHostBridge {
                override fun hasCapability(capId: String) = false
                override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
            }
        }

        val tools = JsPluginAgentTools(
            records = { records },
            hostVersion = 200,
            supportedApi = 2,
            supportedCapabilities = { setOf("core.ui", "cap.storage") },
            runtime = { runtime },
        )

        val defs = Json.parseToJsonElement(tools.toolDefinitions).jsonArray
        assertEquals(1, defs.size)
        val toolName = defs.single().jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
        assertTrue(toolName.contains("pluginDallowed"))
        assertNull(tools.rateLimitKeyOf(toolName))
        assertTrue(tools.isExternalSource(toolName))

        // Invalid JSON arguments rejected before invoking JS.
        assertTrue(tools.execute(toolName, "{}").startsWith("error: invalid_arguments;"))

        // Valid call runs through PluginJsRuntime.
        assertEquals("""echo:{"text":"hi"}""", tools.execute(toolName, """{"text":"hi"}"""))

        // Denied / ungranted / reserved tools are blocked even if called directly by name.
        val deniedName = "plugin_${denied.id.length}_${denied.id.replace('.', 'D')}_echo"
        val ungrantedName = "plugin_${ungranted.id.length}_${ungranted.id.replace('.', 'D')}_echo"
        val reservedName = "plugin_${reserved.id.length}_${reserved.id.replace('.', 'D')}_echo"
        assertTrue(tools.execute(deniedName, """{"text":"hi"}""").startsWith("error: capability_denied;"))
        assertTrue(tools.execute(ungrantedName, """{"text":"hi"}""").startsWith("error: capability_denied;"))
        assertTrue(tools.execute(reservedName, """{"text":"hi"}""").startsWith("error: capability_denied;"))

        // Timeout maps cleanly to an error string.
        toolShouldTimeout = true
        assertEquals("error: plugin_timeout; tool: $toolName", tools.execute(toolName, """{"text":"slow"}"""))
    }

    @Test
    fun commitPluginInstallAndBindSourceTreatsBindFailureAsNonFatalWarning() = runTest {
        var committed = false
        val okOutcome = commitPluginInstallAndBindSource(
            commit = { committed = true },
            bindSource = {},
        )
        assertTrue(committed)
        assertNull(okOutcome.sourceBindWarning)

        var committedWithBadBind = false
        val warnOutcome = commitPluginInstallAndBindSource(
            commit = { committedWithBadBind = true },
            bindSource = { throw IllegalStateException("disk busy") },
        )
        assertTrue(committedWithBadBind)
        assertNotNull(warnOutcome.sourceBindWarning)
        assertEquals("disk busy", warnOutcome.sourceBindWarning)

        assertFailsWith<IllegalStateException> {
            commitPluginInstallAndBindSource(
                commit = { throw IllegalStateException("signature mismatch") },
                bindSource = {},
            )
        }
    }

    @Test
    fun resolveSubscriptionInstallMatchHandlesPlaceholderPendingRebindAndProjectUrl() {
        val sub = PluginRepoSubscription(
            id = "github.com:alice/my-plugin",
            target = RepoSubscriptionTarget(
                forge = RepoForge.GITHUB,
                host = "github.com",
                projectPath = "alice/my-plugin",
                canonicalUrl = "https://github.com/alice/my-plugin",
            ),
            cachedEntry = MarketEntry(
                id = "repo.github_com.alice.my-plugin",
                name = "my-plugin",
                summary = "",
                isWeb = false,
                version = "1.0.0",
                author = "alice",
                versionCode = 3,
                rawType = "js",
            ),
            usesPlaceholderId = true,
        )
        val realRecord = jsRecord("top.dzhz.alice.real").let {
            it.copy(
                versionCode = 3,
                manifest = it.manifest.copy(
                    versionCode = 3,
                    projectUrl = "https://github.com/alice/my-plugin.git",
                ),
            )
        }
        val installed = mapOf("top.dzhz.alice.real" to 3)

        // Matches by normalized projectUrl even when in-memory pending rebinds are empty.
        PluginPendingRebinds.clear(sub.id)
        val byProject = resolveSubscriptionInstallMatch(sub, installed, emptyMap(), listOf(realRecord))
        assertEquals(SubscriptionInstallMatch("top.dzhz.alice.real", 3, isPinnedHere = false), byProject)

        // Matches by recorded pending rebind even without projectUrl metadata.
        PluginPendingRebinds.record(sub.id, "top.dzhz.alice.real")
        try {
            val byPending = resolveSubscriptionInstallMatch(sub, installed, emptyMap(), emptyList())
            assertEquals(SubscriptionInstallMatch("top.dzhz.alice.real", 3, isPinnedHere = false), byPending)
        } finally {
            PluginPendingRebinds.clear(sub.id)
        }
    }

    @Test
    fun jsAgentToolsLazyLoadsUnloadedPluginViaEnsureLoaded() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val runtime = PluginJsRuntime(
            engine = fakeEngine { name, args -> "lazy:$name:$args" },
            dispatcher = dispatcher,
        )
        val record = jsRecord("plugin.lazy")
        var loadCalls = 0
        val tools = JsPluginAgentTools(
            records = { listOf(record) },
            hostVersion = 200,
            supportedApi = 2,
            supportedCapabilities = { setOf("core.ui") },
            runtime = { runtime },
            ensureLoaded = { target ->
                loadCalls++
                runtime.loadPlugin(target, "export {}", "sha-lazy") {
                    object : PluginJsHostBridge {
                        override fun hasCapability(capId: String) = false
                        override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
                        override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
                    }
                }
                true
            },
        )
        val defs = Json.parseToJsonElement(tools.toolDefinitions).jsonArray
        val toolName = defs.single().jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content

        assertEquals(0, loadCalls)
        assertEquals("""lazy:echo:{"text":"hello"}""", tools.execute(toolName, """{"text":"hello"}"""))
        assertEquals(1, loadCalls)
        // Second invocation reuses the active generation without re-loading.
        assertEquals("""lazy:echo:{"text":"again"}""", tools.execute(toolName, """{"text":"again"}"""))
        assertEquals(1, loadCalls)
    }
}
