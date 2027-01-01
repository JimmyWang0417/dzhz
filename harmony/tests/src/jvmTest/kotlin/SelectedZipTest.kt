package com.xjtu.toolbox.platform

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SelectedZipTest {
    private val manifest = "manifest.json"
    private val prefs = "global/stores/app_settings.json"
    private val requested = setOf(manifest, prefs)
    private val invalidText = byteArrayOf(0xc3.toByte(), 0x28)

    @Test fun readsTheOriginalAndroidWriterWithoutInflatingUnrequestedRecords() {
        val expected = mapOf(manifest to """{"version":1}""", prefs to """{"键":"值"}""")
        val bytes = com.xjtu.toolbox.archive.ArchiveIo.zip(
            expected + ("accounts/_sample/files/schedule/data.json" to "other data")
        )
        val codec = CountingCodec()
        assertEquals(expected, selectedZipText(bytes, requested, codec))
        assertEquals(2, codec.inflated)
    }

    @Test fun sharedWriterWorksWithAndroidAndSelectiveReaders() {
        val expected = mapOf(manifest to """{"version":1}""", prefs to """{"键":"值📖"}""")
        val bytes = com.xjtu.toolbox.archive.StoredArchiveZip.encode(expected)
        assertEquals(expected, com.xjtu.toolbox.archive.ArchiveIo.unzip(bytes))
        assertEquals(expected, selectedZipText(bytes, requested, JvmZipCodec))
        assertFailsWith<IllegalArgumentException> {
            com.xjtu.toolbox.archive.StoredArchiveZip.encode(mapOf("../x" to "x"))
        }
        assertFailsWith<IllegalArgumentException> {
            com.xjtu.toolbox.archive.StoredArchiveZip.encode(mapOf(manifest to "字".repeat(700000)))
        }
    }

    @Test fun optionalAppearanceIsSelectedExplicitlyAndIgnoredByLegacyStoreReaders() {
        val path = "optional/appearance.json"
        val files = mapOf(manifest to """{"version":1}""", path to """{"store":"app_settings","suffix":""}""")
        val bytes = com.xjtu.toolbox.archive.StoredArchiveZip.encode(files)
        assertEquals(files, selectedZipText(bytes, requested + path, JvmZipCodec))
        assertEquals(files.filterKeys { it == manifest }, selectedZipText(bytes, requested, JvmZipCodec))
        assertEquals(null, com.xjtu.toolbox.archive.ArchivePaths.parseStorePath(path))
        assertEquals(null, com.xjtu.toolbox.archive.ArchivePaths.parseFilePath(path))
    }

    private class CountingCodec : BoundedZip.Codec by JvmZipCodec {
        var inflated = 0
        override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
            inflated++
            JvmZipCodec.inflateRaw(input, offset, length, emit)
        }
    }

    @Test fun readsOnlyRequestedTextIncludingEmptyAndMultibyteFiles() {
        val text = "x".repeat(65535) + "中文"
        val entries = mapOf(
            "global/" to byteArrayOf(),
            manifest to text.encodeToByteArray(),
            "other.bin" to invalidText,
            prefs to byteArrayOf(),
        )
        for (stored in listOf(true, false)) {
            val codec = CountingCodec()
            val result = selectedZipText(testZip(entries, stored), requested + "missing.json", codec)
            assertEquals(mapOf(manifest to text, prefs to ""), result)
            assertEquals(if (stored) 0 else 2, codec.inflated)
        }
    }

    @Test fun invalidPathsInUnselectedFilesOrDirectoriesFailBeforeInflation() {
        for (bad in listOf("../skip", "/x", "a/../b", "a//", "a/./", "a\\b", "C:/x", "C:x")) {
            val codec = CountingCodec()
            val zip = testZip(mapOf(manifest to byteArrayOf(), bad to byteArrayOf()))
            assertFailsWith<IllegalArgumentException>(bad) { selectedZipText(zip, requested, codec) }
            assertEquals(0, codec.inflated)
        }
    }

    @Test fun selectedEntriesRequireValidUtf8AndCrc() {
        assertFailsWith<IllegalArgumentException> {
            selectedZipText(testZip(mapOf(manifest to invalidText)), requested, JvmZipCodec)
        }
        val zip = testZip(mapOf("a" to "A".encodeToByteArray()), stored = true)
        zip[31] = 'B'.code.toByte()
        assertEquals(emptyMap(), selectedZipText(zip, requested, JvmZipCodec))
        assertFailsWith<IllegalArgumentException> { selectedZipText(zip, setOf("a"), JvmZipCodec) }
    }

    @Test fun countsUnselectedEntriesAgainstTheDirectoryLimit() {
        val zip = testZip((0..2000).associate { "skip-$it" to byteArrayOf() }, stored = true)
        assertFailsWith<IllegalArgumentException> { selectedZipText(zip, requested, JvmZipCodec) }
    }

    @Test fun enforcesBothCumulativeBudgetsBeforeReadingPayloads() {
        val codec = CountingCodec()
        val selectedOverflow = testZip(mapOf(manifest to byteArrayOf(1), prefs to ByteArray(2 * 1024 * 1024)))
        assertFailsWith<IllegalArgumentException> { selectedZipText(selectedOverflow, requested, codec) }
        assertEquals(0, codec.inflated)

        // Deflated entries use data descriptors. Change only the declared size of the last
        // unselected file so the test never allocates or inflates a 64 MiB fixture.
        val zip = testZip(mapOf(manifest to byteArrayOf(1), "other" to byteArrayOf()))
        val buffer = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN)
        val last = (zip.size - 46 downTo 0).first { buffer.getInt(it) == 0x02014b50 }
        buffer.putInt(last + 24, 64 * 1024 * 1024)
        assertFailsWith<IllegalArgumentException> { selectedZipText(zip, requested, codec) }
        assertEquals(0, codec.inflated)
        buffer.putInt(last + 24, 64 * 1024 * 1024 - 1)
        assertEquals(mapOf(manifest to "\u0001"), selectedZipText(zip, requested, codec))
        assertEquals(1, codec.inflated)
    }
}
