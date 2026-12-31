package com.xjtu.toolbox.plugin

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

class PluginJsRuntimeConcurrencyTest {
    private fun jsRecord(id: String, versionCode: Int): PluginRecord = PluginRecord(
        id = id,
        versionCode = versionCode,
        versionName = "$versionCode.0.0",
        enabled = true,
        manifest = PluginManifest(
            id = id,
            name = "Concurrency Demo",
            type = "js",
            version = "$versionCode.0.0",
            versionCode = versionCode,
            pages = listOf(PluginPageManifest("main", "Demo")),
            jsEntry = "plugin.mjs",
            jsRuntime = "js-v1",
        ),
    )

    private fun noopBridge(): PluginJsHostBridge = object : PluginJsHostBridge {
        override fun hasCapability(capId: String) = false
        override suspend fun invoke(capId: String, method: String, argsJson: String, inUserGesture: Boolean) = "{}"
        override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
    }

    private class TrackedSandbox(
        val id: Int,
        private val onClose: () -> Unit = {},
    ) : PluginJsSandboxInstance {
        val closed = AtomicBoolean(false)

        override suspend fun evaluateModule(source: String, entryName: String, cachedBytecode: ByteArray?): ByteArray? =
            null

        override suspend fun openPage(pageId: String, sessionId: String) = Unit
        override suspend fun render(sessionId: String): String = """{"type":"text","text":"gen-$id"}"""
        override suspend fun onAction(
            sessionId: String,
            seq: Long,
            actionId: String,
            value: String?,
            userGesture: Boolean,
        ): String? = null

        override suspend fun onBack(sessionId: String): Boolean = false
        override suspend fun onLifecycle(sessionId: String, event: String) = Unit
        override suspend fun executeTool(name: String, argsJson: String): String = "{}"
        override suspend fun onReminderElapsed(endsAtMs: Long) = Unit
        override fun memoryUsageBytes(): Long = 1024L

        override fun close() {
            closed.set(true)
            onClose()
        }
    }

    @Test
    fun concurrentLoadRetiresDisplacedActiveInstanceAndSessions() {
        val created = AtomicInteger(0)
        val p0Closing = CountDownLatch(1)
        val releaseP0Close = CountDownLatch(1)
        val instances = mutableListOf<TrackedSandbox>()

        val engine = object : PluginJsEngine {
            override val name = "fake"
            override val version = "1.0"
            override fun createInstance(
                meta: PluginJsMeta,
                limits: PluginJsLimits,
                bridge: PluginJsHostBridge,
            ): PluginJsSandboxInstance {
                val id = created.incrementAndGet()
                val sandbox = if (id == 1) {
                    TrackedSandbox(id) {
                        p0Closing.countDown()
                        releaseP0Close.await(5, TimeUnit.SECONDS)
                    }
                } else {
                    TrackedSandbox(id)
                }
                synchronized(instances) {
                    instances += sandbox
                }
                return sandbox
            }
        }

        val runtime = PluginJsRuntime(engine = engine, dispatcher = Dispatchers.Default)
        val pluginId = "top.dzhz.concurrent"
        val gen0 = runBlocking {
            runtime.loadPlugin(jsRecord(pluginId, 1), "export {}", "sha-0") { noopBridge() }
        }

        val genB = AtomicReference<Long?>(null)
        val errB = AtomicReference<Throwable?>(null)
        val threadB = Thread {
            try {
                genB.set(
                    runBlocking {
                        runtime.loadPlugin(jsRecord(pluginId, 2), "export {}", "sha-b") { noopBridge() }
                    },
                )
            } catch (t: Throwable) {
                errB.set(t)
            }
        }
        // Thread B enters retirePlugin(pluginId), removes P0, and pauses inside P0.close()
        // before reserving its own generation.
        threadB.start()
        assertTrue(p0Closing.await(5, TimeUnit.SECONDS))

        // Thread A loads and promotes while activePlugins is empty.
        val genA = runBlocking {
            runtime.loadPlugin(jsRecord(pluginId, 3), "export {}", "sha-a") { noopBridge() }
        }
        assertNotEquals(gen0, genA)
        assertEquals(genA, runtime.activeGeneration(pluginId))
        val sessionA = runtime.openPageSession(pluginId, "main", onTreeJson = {})

        // Release Thread B so it reserves a newer generation and displaces A in activePlugins.
        releaseP0Close.countDown()
        threadB.join(5_000L)
        assertFalse(threadB.isAlive)
        assertNull(errB.get())

        val instanceA = synchronized(instances) { instances[1] }
        val instanceB = synchronized(instances) { instances[2] }
        assertEquals(genB.get(), runtime.activeGeneration(pluginId))
        assertTrue(instanceA.closed.get(), "Displaced active instance must be closed")
        assertFalse(sessionA.applyRender(1L, """{"type":"text","text":"after-displace"}"""))
        assertFalse(instanceB.closed.get(), "Replacement active instance must stay open")
    }
}
