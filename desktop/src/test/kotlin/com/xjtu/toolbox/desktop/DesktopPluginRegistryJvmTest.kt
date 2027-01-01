package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.plugin.PluginArchiveStore
import com.xjtu.toolbox.plugin.PluginFiles
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DesktopPluginRegistryJvmTest {
    @Test
    fun unreadableRegistryCannotTriggerOrphanCleanupAndRefreshCanRetry() = runTest {
        val root = Files.createTempDirectory("plugin-registry").toFile()
        val registry = root.resolve("registry.json")
        val archive = root.resolve("sample-1.zip")
        val disk = DesktopPluginFiles { root }
        val removed = mutableListOf<String>()
        val files = object : PluginFiles by disk {
            override fun read(key: String, limit: Int) = disk.read(key, minOf(limit, 32))
            override fun remove(key: String) { removed += key }
        }
        val store = PluginArchiveStore(files, 1, { error("unexpected inspection") }, { null })
        try {
            assertNull(disk.read(registry.name, 32))
            archive.writeBytes(byteArrayOf(1))
            registry.writeBytes(ByteArray(33))
            assertFailsWith<IOException> { store.refresh() }
            assertTrue(removed.isEmpty())
            assertTrue(registry.delete())
            assertTrue(registry.mkdir())
            assertFailsWith<IOException> { store.refresh() }
            assertTrue(removed.isEmpty())
            assertTrue(registry.delete())
            val emptyRegistry = """{"plugins":[]}""".encodeToByteArray()
            registry.writeBytes(emptyRegistry)
            assertContentEquals(emptyRegistry, disk.read(registry.name, emptyRegistry.size))
            store.refresh()
            assertEquals(listOf(archive.name), removed)
        } finally {
            registry.delete()
            archive.delete()
            root.delete()
        }
    }
}
