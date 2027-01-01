@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.ios

import com.xjtu.toolbox.plugin.PluginArchiveStore
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID

class IosPluginFilesTest {
    @Test
    fun onlyMissingFilesAreAbsentAndFailedRegistryReadsCanRetry() = runTest {
        val root = NSTemporaryDirectory().trimEnd('/') + "/" + NSUUID().UUIDString
        val fm = NSFileManager.defaultManager
        val files = IosPluginFiles { root }
        val key = "registry.json"
        val bytes = byteArrayOf(1, 2, 3)
        try {
            assertNull(files.read(key, 8))
            files.replace("example-1.zip", bytes)
            assertFailsWith<IllegalArgumentException> { files.read("example-1.zip", 2) }
            // An existing but unreadable registry must not make the package appear orphaned.
            assertTrue(fm.createDirectoryAtPath("$root/$key", false, null, null))
            assertFailsWith<IllegalStateException> { files.read(key, 1_024) }
            val store = PluginArchiveStore(files, 120, { error("Unexpected inspection") }, { null })
            assertFailsWith<IllegalStateException> { store.refresh() }
            assertContentEquals(bytes, files.read("example-1.zip", bytes.size))

            files.remove(key)
            files.replace(key, """{"plugins":[]}""".encodeToByteArray())
            store.refresh()
            // Only the successful empty registry can authorize cleanup.
            assertNull(files.read("example-1.zip", bytes.size))
        } finally {
            fm.removeItemAtPath(root, null)
        }
    }
}
