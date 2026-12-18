package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.platform.JvmZipCodec
import com.xjtu.toolbox.platform.testZip
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import kotlin.test.*

class PluginInspectionTest {
    private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val payload = "示例".encodeToByteArray()
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
    private fun archive(size: Long = payload.size.toLong()): MutableMap<String, ByteArray> {
        val key = Base64.getEncoder().encodeToString(keys.public.encoded)
        val bytes = """{"id":"test.web","name":"测试","versionCode":1,"type":"web","pubkey":"$key",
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
}
