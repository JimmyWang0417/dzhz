package com.xjtu.toolbox.plugin

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest

class PluginArchiveStorePrepareTest {
    private class MemoryPluginFiles : PluginFiles {
        private val data = mutableMapOf<String, ByteArray>()
        override fun read(key: String, limit: Int): ByteArray? = data[key]?.copyOf()
        override fun replace(key: String, bytes: ByteArray) {
            data[key] = bytes.copyOf()
        }
        override fun remove(key: String) {
            data.remove(key)
        }
        override fun names(): List<String> = data.keys.toList()
    }

    private val signerSha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

    private fun storeFor(
        manifest: PluginManifest,
        files: PluginFiles = MemoryPluginFiles(),
        unsupported: (PluginManifest) -> String? = { null },
    ): PluginArchiveStore {
        val pkgManifest = PluginPackageManifest(
            id = manifest.id,
            name = manifest.name,
            version = manifest.version,
            versionCode = manifest.versionCode,
            type = manifest.type,
            js = PluginJsPart(runtime = manifest.jsRuntime, entry = manifest.jsEntry),
        )
        val inspected = InspectedPackage(
            manifest = pkgManifest,
            runtime = manifest,
            signerSha256 = signerSha,
            files = emptyMap(),
        )
        return PluginArchiveStore(
            files = files,
            hostVersion = 200,
            inspect = { inspected },
            unsupported = unsupported,
        )
    }

    private fun sampleManifest(id: String = "top.dzhz.plugin.real", versionCode: Int = 10) = PluginManifest(
        id = id,
        name = "Real Plugin",
        type = "js",
        version = "1.0.0",
        versionCode = versionCode,
        jsEntry = "plugin.mjs",
        jsRuntime = SUPPORTED_JS_RUNTIME,
    )

    @Test
    fun registryReadFailureDoesNotDeleteArchivesAndTheSameStoreCanRetry() = runTest {
        val files = MemoryPluginFiles()
        val manifest = sampleManifest()
        val bytes = byteArrayOf(1, 2, 3)
        val original = storeFor(manifest, files)
        original.commit(original.prepare(bytes))
        val installed = files.names().toSet()
        files.replace("unused-1.zip", bytes)
        var attempts = 0
        val retry = storeFor(manifest, object : PluginFiles by files {
            override fun read(key: String, limit: Int): ByteArray? {
                if (key == "registry.json") when (++attempts) {
                    1 -> error("temporary failure")
                    2 -> return null // A faulty platform implementation hid an existing registry.
                }
                return files.read(key, limit)
            }
        })
        repeat(2) {
            assertFailsWith<IllegalStateException> { retry.refresh() }
            assertEquals(installed + "unused-1.zip", files.names().toSet())
        }
        retry.refresh()
        assertEquals(installed, files.names().toSet())
        val record = retry.records.value.single()
        assertEquals(manifest.id, record.id)
        assertContentEquals(bytes, retry.bytes(record))
    }

    @Test
    fun runtimeWithoutPreviouslyRequiredCapabilityKeepsPackageButRejectsActivation() = runTest {
        val files = MemoryPluginFiles()
        val manifest = sampleManifest().copy(requiredCapabilities = listOf("cap.agent_handoff"))
        val original = storeFor(manifest, files)
        original.commit(original.prepare(byteArrayOf(1, 2, 3)))
        original.setEnabled(manifest.id, true)
        val limited = storeFor(manifest, files) { it.requiredCapabilities.singleOrNull() }
        limited.refresh()
        assertEquals(false, limited.records.value.single().enabled)
        assertFailsWith<IllegalArgumentException> { limited.setEnabled(manifest.id, true) }
        assertFailsWith<IllegalArgumentException> { limited.update(manifest.id) { it.copy(enabled = true) } }
        assertEquals(false, limited.records.value.single().enabled)
        limited.update(manifest.id) { null }
        assertEquals(emptyList(), limited.records.value)
    }

    @Test
    fun prepareAllowsProvisionalRepoPlaceholderIdWhenExplicitlyFlagged() = runTest {
        val store = storeFor(sampleManifest())
        val placeholderSource = MarketEntry(
            id = "repo.github_com.alice.real-plugin",
            name = "real-plugin",
            summary = "",
            isWeb = false,
            version = "1.0.0",
            author = "alice",
            versionCode = 10,
            rawType = "js",
        )
        val review = store.prepare(byteArrayOf(1, 2, 3), source = placeholderSource, usesPlaceholderId = true)
        assertEquals("top.dzhz.plugin.real", review.manifest.id)
    }

    @Test
    fun prepareRejectsPlaceholderShapedRealIdWhenFlagIsFalse() = runTest {
        val store = storeFor(sampleManifest())
        val realLookingSource = MarketEntry(
            id = "repo.github_com.alice.tool",
            name = "tool",
            summary = "",
            isWeb = false,
            version = "1.0.0",
            author = "alice",
            versionCode = 10,
            rawType = "js",
        )
        assertFailsWith<IllegalArgumentException> {
            store.prepare(byteArrayOf(1, 2, 3), source = realLookingSource, usesPlaceholderId = false)
        }
    }

    @Test
    fun prepareRejectsMismatchedRealManifestId() = runTest {
        val store = storeFor(sampleManifest())
        val wrongSource = MarketEntry(
            id = "top.dzhz.plugin.other",
            name = "other",
            summary = "",
            isWeb = false,
            version = "1.0.0",
            author = "alice",
            versionCode = 10,
            rawType = "js",
        )
        assertFailsWith<IllegalArgumentException> {
            store.prepare(byteArrayOf(1, 2, 3), source = wrongSource)
        }
    }
}
