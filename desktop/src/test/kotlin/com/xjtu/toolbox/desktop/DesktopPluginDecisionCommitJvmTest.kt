package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.plugin.PACKAGE_MANIFEST_NAME
import com.xjtu.toolbox.plugin.PACKAGE_SIGNATURE_NAME
import com.xjtu.toolbox.plugin.PluginArchiveStore
import com.xjtu.toolbox.plugin.PluginFiles
import com.xjtu.toolbox.plugin.PluginUpdateSource
import com.xjtu.toolbox.plugin.inspectPluginPackage
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DesktopPluginDecisionCommitJvmTest {
    private val id = "top.dzhz.sample"
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val files = mutableMapOf<String, ByteArray>()
    private var failRegistry = false
    private var failMetadata = false
    private val metadata = keyValueStore("test_plugin_decisions_${UUID.randomUUID()}")
    private val decisions = DesktopCapabilityDecisionStore(object : KeyValueStore by metadata {
        override fun putStringDurably(key: String, value: String?) {
            if (failMetadata && value != null) error("metadata write failed")
            metadata.putStringDurably(key, value)
        }
    })
    private val archive = PluginArchiveStore(
        files = object : PluginFiles {
            override fun read(key: String, limit: Int): ByteArray? = files[key]?.copyOf()
            override fun replace(key: String, bytes: ByteArray) {
                if (failRegistry && key == "registry.json") error("registry write failed")
                files[key] = bytes.copyOf()
            }
            override fun remove(key: String) {
                files.remove(key)
            }
            override fun names() = files.keys.toList()
        },
        hostVersion = DESKTOP_HOST_VERSION,
        inspect = { bytes ->
            val code = bytes.single().toInt()
            val pubkey = Base64.getEncoder().encodeToString(keys.public.encoded)
            val manifest = """
                {"id":"$id","name":"Demo","versionCode":$code,"type":"web","pubkey":"$pubkey",
                 "web":{"startUrl":"https://example.org/","origins":["https://example.org"]},"files":[]}
            """.trimIndent().encodeToByteArray()
            val signature = Signature.getInstance("SHA256withECDSA").run {
                initSign(keys.private)
                update(manifest)
                Base64.getEncoder().encode(sign())
            }
            val entries = mapOf(PACKAGE_MANIFEST_NAME to manifest, PACKAGE_SIGNATURE_NAME to signature)
            inspectPluginPackage(entries.keys.toList(), supportedApi = 2) { name, consume ->
                entries.getValue(name).let { consume(it, it.size) }
            }
        },
        unsupported = ::desktopUnsupportedManifestReason,
    )

    private suspend fun commit(review: PluginArchiveStore.Review, source: String) =
        decisions.commit(archive, review, emptyList(), listOf("cap.agent_handoff"), source)

    private fun current() = decisions.applyDecision(archive.records.value.single())

    @Test
    fun metadataFailureAllowsRetryAndStaleReviewCannotOverwriteIt() = runTest {
        val review = archive.prepare(byteArrayOf(1))
        failMetadata = true
        assertFailsWith<IllegalStateException> { commit(review, "failed") }
        assertTrue(archive.records.value.isEmpty())
        assertTrue(files.isEmpty())

        failMetadata = false
        commit(review, "market")
        assertEquals(listOf("cap.agent_handoff"), current().deniedCapabilities)
        assertFailsWith<IllegalStateException> { commit(review, "stale") }
        assertEquals("market", current().updateSource)
    }

    @Test
    fun registryFailureKeepsPreviousArchiveAndDecisionsUntilRetry() = runTest {
        commit(archive.prepare(byteArrayOf(1)), "old")
        val upgrade = archive.prepare(byteArrayOf(2))
        failRegistry = true
        assertFailsWith<IllegalStateException> { commit(upgrade, "failed") }
        assertEquals(1, current().versionCode)
        assertEquals("old", current().updateSource)
        assertNotNull(files["$id-1.zip"])
        assertNull(metadata.getString("$id:2"))

        failRegistry = false
        commit(upgrade, "new")
        assertEquals("new", current().updateSource)
        assertNull(metadata.getString("$id:1"))
        assertNotNull(metadata.getString("$id:2"))
    }

    @Test
    fun onlySuccessfulUninstallResetsRepositoryBindingBeforeLocalReinstall() = runTest {
        val repo = PluginUpdateSource.RepoSubscription("repo", "https://github.com/example/demo")
        val bindings = mutableMapOf<String, PluginUpdateSource>(id to repo)
        commit(archive.prepare(byteArrayOf(1)), "repo:${repo.canonicalUrl}")
        failRegistry = true
        assertFailsWith<IllegalStateException> { decisions.uninstall(archive, id, bindings::set) }
        assertEquals(repo, bindings[id])
        assertNotNull(metadata.getString("$id:1"))

        failRegistry = false
        assertNull(decisions.uninstall(archive, id, bindings::set))
        assertNull(metadata.getString("$id:1"))
        commit(archive.prepare(byteArrayOf(1)), "local")
        assertEquals("local", current().updateSource)
        assertEquals(PluginUpdateSource.Market, bindings[id])
    }

    @Test
    fun failedSourceResetReportsWarningWithoutUndoingUninstall() = runTest {
        commit(archive.prepare(byteArrayOf(1)), "market")
        val warning = decisions.uninstall(archive, id) { _, _ -> error("binding write failed") }
        assertEquals("binding write failed", warning?.message)
        assertTrue(archive.records.value.isEmpty())
        assertNull(files["$id-1.zip"])
        assertNull(metadata.getString("$id:1"))
    }

    @Test
    fun legacyDecisionsApplyOnlyToTheMatchingVersionUntilUpgradeSucceeds() = runTest {
        archive.commit(archive.prepare(byteArrayOf(1)))
        metadata.putStringDurably(id, """{"versionCode":2,"updateSource":"wrong"}""")
        assertEquals("", current().updateSource)
        metadata.putStringDurably(id, """{"versionCode":1,"denied":["cap.storage"],"updateSource":"legacy"}""")
        val upgrade = archive.prepare(byteArrayOf(2))
        failRegistry = true
        assertFailsWith<IllegalStateException> { commit(upgrade, "failed") }
        assertEquals("legacy", current().updateSource)
        assertEquals(listOf("cap.storage"), current().deniedCapabilities)

        failRegistry = false
        commit(upgrade, "new")
        assertEquals("new", current().updateSource)
        assertNull(metadata.getString(id))
    }
}
