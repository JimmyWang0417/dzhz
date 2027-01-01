package com.xjtu.toolbox.ios

import com.xjtu.toolbox.plugin.PluginArchiveStore
import com.xjtu.toolbox.plugin.PluginFiles
import com.xjtu.toolbox.plugin.PluginManifest
import com.xjtu.toolbox.plugin.PluginRecord
import com.xjtu.toolbox.plugin.PluginRegistryFile
import com.xjtu.toolbox.util.AppJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class IosPluginUninstallTest {
    private val id = "top.dzhz.demo"
    private val record = PluginRecord(
        id = id, versionCode = 1, versionName = "1", signerSha256 = "a".repeat(64),
        manifest = PluginManifest(id = id, name = "Demo", versionCode = 1, type = "web"),
    )
    private val files = object : PluginFiles {
        var failWrite = false
        var failRead = false
        val data = mutableMapOf(
            "registry.json" to AppJson.encodeToString(
                PluginRegistryFile.serializer(), PluginRegistryFile(listOf(record)),
            ).encodeToByteArray(),
            "$id-1.zip" to byteArrayOf(1),
        )

        override fun read(key: String, limit: Int): ByteArray? {
            if (key == "registry.json" && failRead) error("registry unavailable")
            return data[key]
        }
        override fun names() = data.keys.toList()
        override fun remove(key: String) { data.remove(key) }
        override fun replace(key: String, bytes: ByteArray) {
            if (key == "registry.json" && failWrite) error("disk full")
            data[key] = bytes
        }
    }

    private fun store() = PluginArchiveStore(files, 120, { error("unexpected inspection") }, { null })

    private val markers = mutableMapOf<String, String>()
    private var refuseMarker = false

    private fun removals(
        archive: PluginArchiveStore,
        lifecycle: IosPluginLifecycle = IosPluginLifecycle(),
        cleanup: (String) -> Unit,
    ) = IosPluginUninstalls(
        archive, lifecycle, { markers.keys.toSet() },
        { key, value ->
            check(!refuseMarker)
            if (value == null) markers.remove(key) else markers[key] = value
        },
        cleanup,
    )

    @Test
    fun failedRegistryWritePreservesInstallationAndDataUntilRetry() = runTest {
        val archive = store()
        archive.refresh()
        val lifecycle = IosPluginLifecycle()
        val data = mutableSetOf("consent", "storage", "pins")
        val before = data.toSet()
        var visible = archive.records.value
        val queue = removals(archive, lifecycle) { data.clear() }
        suspend fun uninstall() = queue.uninstall(id) { visible = archive.records.value }

        refuseMarker = true
        assertFailsWith<IllegalStateException> { uninstall() }
        assertTrue(markers.isEmpty())
        assertEquals(listOf(record), store().also { it.refresh() }.records.value)
        refuseMarker = false

        files.failWrite = true
        assertFailsWith<IllegalStateException> { uninstall() }
        assertEquals(before, data)
        assertEquals(0L, lifecycle.activeEpoch(id))
        assertEquals(listOf(record), visible)
        assertEquals(listOf(record), store().also { it.refresh() }.records.value)
        assertTrue("$id-1.zip" in files.data)

        // A leftover marker cannot authorize cleanup if the installed record survived.
        assertEquals(1, markers.size)
        removals(store()) { error("Still installed") }.refreshAndRetry()
        assertEquals(before, data)

        files.failWrite = false
        uninstall()
        assertTrue(data.isEmpty())
        assertNull(lifecycle.activeEpoch(id))
        assertTrue(visible.isEmpty())
        assertTrue("$id-1.zip" !in files.data)
        assertTrue(markers.isEmpty())
    }

    @Test
    fun cleanupFailuresDoNotSkipOtherStepsAndUninstallCanRetryAfterRestart() = runTest {
        val archive = store()
        archive.refresh()
        var visible = archive.records.value
        val done = mutableListOf<String>()
        val queue = removals(archive) {
            runIosCleanupSteps(
                { error("storage") },
                { done += "consent" },
                { error("pins") },
                { done += "binding" },
            )
        }
        val failure = assertFailsWith<IllegalStateException> {
            queue.uninstall(id) {
                visible = archive.records.value
                error("refresh")
            }
        }
        assertEquals("storage", failure.message)
        assertEquals(listOf("pins", "refresh"), failure.suppressedExceptions.map { it.message })
        assertEquals(listOf("consent", "binding"), done)
        assertTrue(visible.isEmpty())
        assertEquals(1, markers.size)

        val reopened = removals(store()) { done += it }
        reopened.uninstall(id) {}
        assertEquals(listOf("consent", "binding", id), done)
        assertTrue(markers.isEmpty())
        reopened.uninstall(id) { error("Nothing left to refresh") }
        assertEquals(3, done.size)
    }

    @Test
    fun retryLoadsRegistryFirstAndOnlyClearsTheMarkerAfterSuccessfulCleanup() = runTest {
        assertFailsWith<IllegalStateException> {
            removals(store()) { error("storage") }.uninstall(id) {}
        }
        var attempts = 0
        val reopened = removals(store()) { attempts++ }
        files.failRead = true
        assertFailsWith<IllegalStateException> { reopened.refreshAndRetry() }
        assertEquals(0, attempts)
        assertEquals(1, markers.size)
        files.failRead = false
        reopened.refreshAndRetry("another.plugin")
        assertEquals(0, attempts)
        refuseMarker = true
        assertFailsWith<IllegalStateException> { reopened.refreshAndRetry(id) }
        assertEquals(1, attempts)
        assertEquals(1, markers.size)
        refuseMarker = false
        reopened.refreshAndRetry(id)
        assertEquals(2, attempts)
        assertTrue(markers.isEmpty())
        reopened.refreshAndRetry()
        assertEquals(2, attempts)
    }
}
