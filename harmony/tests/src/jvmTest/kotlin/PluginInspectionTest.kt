package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.platform.JvmZipCodec
import com.xjtu.toolbox.platform.testZip
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import kotlin.test.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class PluginInspectionTest {
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val payload = "示例".encodeToByteArray()
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
    private fun archive(size: Long = payload.size.toLong(), version: Int = 1): MutableMap<String, ByteArray> {
        val key = Base64.getEncoder().encodeToString(keys.public.encoded)
        val bytes = """{"id":"test.web","name":"测试","versionCode":$version,"type":"web","pubkey":"$key",
            "web":{"startUrl":"https://example.org/","origins":["https://example.org"]},
            "files":[{"path":"asset","size":$size,"sha256":"${hash(payload)}"}]}""".encodeToByteArray()
        val sig = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(bytes)
            sign()
        }
        return mutableMapOf(PACKAGE_MANIFEST_NAME to bytes, PACKAGE_SIGNATURE_NAME to Base64.getMimeEncoder().encode(sig),
            "asset" to payload)
    }

    private fun inspect(data: Map<String, ByteArray>, reads: MutableList<String> = mutableListOf()) =
        inspectPluginPackage(data.keys.toList(), 2) { name, consume ->
            reads += name
            data.getValue(name).forEach { consume(byteArrayOf(it, 0), 1) }
        }

    @Test fun checksRawManifestAndOnlyDeclaredFiles() {
        val reads = mutableListOf<String>()
        val result = inspect(archive().apply { put("other", byteArrayOf(1)) }, reads)
        assertEquals(hash(keys.public.encoded), result.signerSha256)
        assertTrue(result.runtime.isWeb)
        assertEquals(listOf(PACKAGE_MANIFEST_NAME, PACKAGE_SIGNATURE_NAME, "asset"), reads)
    }

    @Test fun validJsonWithAlteredWhitespaceIsRejectedBeforePayload() {
        val data = archive()
        data[PACKAGE_MANIFEST_NAME] = data.getValue(PACKAGE_MANIFEST_NAME) + 32.toByte()
        val reads = mutableListOf<String>()
        assertFailsWith<IllegalArgumentException> { inspect(data, reads) }
        assertFalse("asset" in reads)
    }

    @Test fun rejectsTruncationExtraBytesAndSubstitution() {
        for (value in listOf(payload.copyOf(1), payload + 1.toByte(), ByteArray(payload.size))) {
            assertFailsWith<IllegalArgumentException> { inspect(archive().apply { put("asset", value) }) }
        }
    }

    @Test fun rejectsOverflowBeforeReadingPayload() {
        val reads = mutableListOf<String>()
        assertFailsWith<IllegalArgumentException> { inspect(archive(Long.MAX_VALUE), reads) }
        assertFalse("asset" in reads)
    }

    @Test fun extractionRechecksBytesAndDoesNotWritePastDeclaredSize() {
        val file = inspect(archive()).files.getValue("asset")
        var written = 0
        val reader = PluginEntryReader { _, consume -> consume(payload, payload.size); consume(payload, 1) }
        assertFailsWith<IllegalArgumentException> { verifyPluginEntry(reader, file) { _, n -> written += n } }
        assertEquals(payload.size, written)
        assertFailsWith<IllegalArgumentException> {
            verifyPluginEntry(PluginEntryReader { _, consume -> consume(ByteArray(payload.size), payload.size) }, file)
        }
    }

    @Test fun archiveUsesSignedFilesOnlyAndChecksPathsBeforeExtraction() {
        val data = archive().apply { put("extra", byteArrayOf(1)) }
        val zip = PluginArchive(testZip(data), JvmZipCodec, 2)
        assertTrue(zip.inspected.runtime.isWeb)
        val out = java.io.ByteArrayOutputStream()
        zip.copyVerified("asset") { bytes, count -> out.write(bytes, 0, count) }
        assertContentEquals(payload, out.toByteArray())
        assertFailsWith<IllegalArgumentException> { zip.copyVerified("extra") { _, _ -> fail() } }
        data["../outside"] = payload
        assertFailsWith<IllegalArgumentException> { PluginArchive(testZip(data), JvmZipCodec, 2) }
    }

    @Test fun archiveRechecksStoredPayloadAfterInspection() {
        val bytes = testZip(archive(), stored = true)
        val zip = PluginArchive(bytes, JvmZipCodec, 2)
        val offset = (0..bytes.size - payload.size).last { i -> payload.indices.all { bytes[i + it] == payload[it] } }
        bytes[offset] = 0
        assertFailsWith<IllegalArgumentException> { zip.copyVerified("asset") { _, _ -> } }
    }

    @Test fun consentIsBoundToThePreviouslyInspectedRecord() {
        val signed = inspect(archive())
        val first = object : PluginInstallReview {
            override val manifest = signed.runtime
            override val previousRecord: PluginRecord? = null
        }
        first.requireCurrent(emptyList())
        val installed = first.installRecord(signed.signerSha256, 42)
        assertEquals(signed.signerSha256, installed.signerSha256)
        assertTrue(installed.enabled)
        assertFalse(installed.toolsEnabled)
        assertEquals("test.web/1", installed.root)
        assertFailsWith<IllegalStateException> { first.requireCurrent(listOf(installed)) }
        val update = object : PluginInstallReview {
            override val manifest = signed.runtime.copy(versionCode = 2)
            override val previousRecord = installed
        }
        update.requireCurrent(listOf(installed))
        assertTrue(update.isUpdate)
        assertFailsWith<IllegalStateException> { update.requireCurrent(emptyList()) }
        assertFailsWith<IllegalStateException> { update.requireCurrent(listOf(installed.copy(enabled = false))) }
    }

    private class MemoryFiles : PluginFiles {
        val values = mutableMapOf<String, ByteArray>()
        var failRegistry = false
        override fun read(key: String, limit: Int) = values[key]?.copyOf()
        override fun replace(key: String, bytes: ByteArray) {
            if (failRegistry && key == "registry.json") error("disk full")
            values[key] = bytes.copyOf()
        }
        override fun remove(key: String) { values.remove(key) }
        override fun names() = values.keys.toList()
    }

    private fun storage(files: MemoryFiles) = PluginArchiveStore(files, 109,
        { PluginArchive(it, JvmZipCodec, 0).inspected }, { if (it.isWeb) null else "unsupported" })

    @Test fun changeDuringWebVerificationCannotOpenTheOldPage() = runTest {
        var afterInspect: (() -> Unit)? = null
        val manager = PluginArchiveStore(MemoryFiles(), 109, {
            PluginArchive(it, JvmZipCodec, 0).inspected.also { afterInspect?.invoke() }
        }, { null })
        manager.commit(manager.prepare(testZip(archive())))
        afterInspect = {
            launch(start = CoroutineStart.UNDISPATCHED) {
                manager.update("test.web") { it.copy(enabled = false) }
            }
        }
        assertFailsWith<IllegalStateException> { manager.openWeb("test.web") }
        assertFalse(manager.records.value.single().enabled)
    }

    @Test fun anOpenWebPageCannotSurviveReenableVpnChangeUpgradeOrUninstall() = runTest {
        val manager = storage(MemoryFiles())
        manager.commit(manager.prepare(testZip(archive())))
        suspend fun revokedBy(change: suspend () -> Unit) {
            val page = manager.openWeb("test.web")
            var starts = 0
            page.enqueue { starts++ }
            val closed = async(start = CoroutineStart.UNDISPATCHED) { page.awaitRemoval() }
            assertFalse(closed.isCompleted)
            change()
            assertFalse(page.current())
            page.enqueue { starts++ }
            assertEquals(1, starts)
            closed.await()
        }
        revokedBy {
            manager.update("test.web") { it.copy(enabled = false) }
            assertFailsWith<IllegalStateException> { manager.openWeb("test.web") }
            manager.update("test.web") { it.copy(enabled = true) }
        }
        revokedBy { manager.update("test.web") { it.copy(vpnOverride = true) } }
        revokedBy { manager.commit(manager.prepare(testZip(archive(version = 2)))) }
        revokedBy { manager.update("test.web") { null } }
        assertFailsWith<IllegalArgumentException> { manager.openWeb("test.web") }
    }

    @Test fun installRestartInterruptedUpgradeAndUninstall() = runTest {
        val disk = MemoryFiles()
        val first = storage(disk)
        val one = first.prepare(testZip(archive()))
        assertTrue(disk.values.isEmpty())
        first.commit(one)
        val previous = first.records.value.single()
        val second = first.prepare(testZip(archive(version = 2)))
        disk.failRegistry = true
        assertFailsWith<IllegalStateException> { first.commit(second) }
        assertEquals(previous, first.records.value.single())
        assertFalse("test.web-2.zip" in disk.values)
        disk.failRegistry = false
        disk.values["test.web-2.zip"] = second.archive
        val restarted = storage(disk)
        restarted.refresh()
        assertFalse("test.web-2.zip" in disk.values)
        assertEquals(previous.manifest, restarted.verifyInstalled(previous).runtime)
        restarted.commit(second)
        assertFalse("test.web-1.zip" in disk.values)
        assertFailsWith<IllegalArgumentException> { restarted.prepare(testZip(archive())) }
        restarted.update("test.web") { it.copy(enabled = false) }
        assertFalse(restarted.records.value.single().enabled)
        restarted.update("test.web") { null }
        assertEquals(setOf("registry.json"), disk.values.keys)
        val after = storage(disk)
        after.refresh()
        assertTrue(after.records.value.isEmpty())
    }

    @Test fun staleConsentWrongCatalogAndDamagedRegistryFailClosed() = runTest {
        val disk = MemoryFiles()
        val manager = storage(disk)
        val bytes = testZip(archive())
        val offer = MarketEntry("test.web", "Web", "", true, "1", "Author", versionCode = 1)
        for (wrong in listOf(offer.copy(id = "bad.id"), offer.copy(isWeb = false), offer.copy(versionCode = 2))) {
            assertFailsWith<IllegalArgumentException> { manager.prepare(bytes, wrong) }
        }
        val review = manager.prepare(bytes, offer)
        manager.commit(review)
        assertFailsWith<IllegalStateException> { manager.commit(review) }
        disk.values["registry.json"] = byteArrayOf(1)
        val restarted = storage(disk)
        assertFails { restarted.refresh() }
        assertTrue("test.web-1.zip" in disk.values)
        assertFails { restarted.prepare(bytes) }
    }

    @Test fun missingOrNullRegistryListCannotDeleteInstalledPackages() = runTest {
        val disk = MemoryFiles()
        val manager = storage(disk)
        val bytes = testZip(archive())
        manager.commit(manager.prepare(bytes))
        val valid = disk.values.getValue("registry.json")
        for (invalid in listOf("{}", """{"plugins":null}""", """{"other":[]}""", """{"plugins":{}}""")) {
            disk.values["registry.json"] = invalid.encodeToByteArray()
            val restarted = storage(disk)
            assertFails { restarted.refresh() }
            assertFails { restarted.prepare(bytes) }
            assertContentEquals(bytes, disk.values["test.web-1.zip"])
            disk.values["registry.json"] = valid
            restarted.refresh()
            assertEquals("test.web", restarted.records.value.single().id)
        }
    }

    @Test fun damagedActivationCannotReenableOrTriggerCleanupOnRestart() = runTest {
        val disk = MemoryFiles()
        val manager = storage(disk)
        val bytes = testZip(archive())
        manager.commit(manager.prepare(bytes))
        val enabled = disk.values.getValue("registry.json").decodeToString()
        assertTrue("\"enabled\":true" in enabled)
        assertTrue(storage(disk).also { it.refresh() }.records.value.single().enabled)

        manager.update("test.web") { it.copy(enabled = false) }
        val disabled = disk.values.getValue("registry.json")
        val text = disabled.decodeToString()
        val field = "\"enabled\":false,"
        assertTrue(field in text)
        for (replacement in listOf("", "\"enabled\":null,", "\"enabled\":\"true\",")) {
            val damaged = text.replaceFirst(field, replacement).encodeToByteArray()
            disk.values["registry.json"] = damaged
            disk.values["test.web-2.zip"] = bytes
            val restarted = storage(disk)
            assertFails { restarted.refresh() }
            assertFails { restarted.update("test.web") { it.copy(enabled = true) } }
            assertTrue(restarted.records.value.isEmpty())
            assertContentEquals(damaged, disk.values["registry.json"])
            assertContentEquals(bytes, disk.values["test.web-1.zip"])
            assertContentEquals(bytes, disk.values["test.web-2.zip"])

            disk.values["registry.json"] = disabled
            restarted.refresh()
            assertFalse(restarted.records.value.single().enabled)
            assertFalse("test.web-2.zip" in disk.values)
        }
    }

    @Test fun signedWebNavigationUsesManifestAndUserVpnChoice() {
        val signed = inspect(archive())
        val item = PluginRecord(id = signed.runtime.id, versionCode = 1, versionName = "1",
            manifest = signed.runtime.copy(webVpn = "optional_on"))
        assertEquals(listOf("https://gateway.example.org"), item.webTarget("https://gateway.example.org", { "vpn" }).origins)
        val direct = item.copy(vpnOverride = false).webTarget("https://gateway.example.org", { fail() })
        assertEquals(signed.runtime.webStartUrl, direct.url)
        assertEquals(signed.runtime.webOrigins, direct.origins)
        assertFails { item.copy(enabled = false).webTarget("", { fail() }) }
    }
}
