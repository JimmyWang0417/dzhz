package com.xjtu.toolbox.platform

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** [BoundedZip] 与 [selectedZipText] 的跨平台单测（纯 Kotlin 构造 ZIP32 与 CRC32）。 */
class BoundedZipTest {

    private data class Spec(
        val name: String,
        val payload: ByteArray,
        val method: Int = 0,
        val compressed: ByteArray = payload,
        val flags: Int = 0,
        val localNameOverride: ByteArray? = null,
        val localCrcOverride: UInt? = null,
        val declaredSizeOverride: Int? = null,
        val crcOverride: UInt? = null,
        val rawNameBytes: ByteArray? = null,
    )

    private object TestCodec : BoundedZip.Codec {
        override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
            // 测试用桩：直接把字节当成明文分块吐出（用于验证 deflate 分支、大小校验与 CRC 校验）
            var pos = 0
            while (pos < length) {
                val n = minOf(3, length - pos)
                val chunk = input.copyOfRange(offset + pos, offset + pos + n)
                emit(chunk, n)
                pos += n
            }
        }

        override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt = computeCrc32(previous, chunk, count)
    }

    @Test
    fun readsStoredEntriesAndVerifiesNamesAndSizes() {
        val alpha = "hello world".encodeToByteArray()
        val empty = ByteArray(0)
        val zipBytes = buildZip(listOf(Spec("a.txt", alpha), Spec("empty.txt", empty)))
        val zip = BoundedZip(zipBytes, maxEntries = 10, maxEntryBytes = 1024, codec = TestCodec)
        assertEquals(listOf("a.txt", "empty.txt"), zip.names)
        assertEquals(alpha.size, zip.size("a.txt"))
        assertEquals(0, zip.size("empty.txt"))
        assertContentEquals(alpha, readAll(zip, "a.txt"))
        assertContentEquals(empty, readAll(zip, "empty.txt"))
    }

    @Test
    fun readsDeflateEntryAndSupportsDataDescriptorFlag() {
        val payload = "deflated-payload-12345".encodeToByteArray()
        val zipBytes = buildZip(
            listOf(Spec("d.txt", payload, method = 8, flags = 8, localCrcOverride = 0u)),
        )
        val zip = BoundedZip(zipBytes, maxEntries = 10, maxEntryBytes = 1024, codec = TestCodec)
        assertContentEquals(payload, readAll(zip, "d.txt"))
    }

    @Test
    fun rejectsCorruptOrDisallowedArchivesAndEntries() {
        // 缺少 EOCD
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(ByteArray(10), maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        }
        // 条目数量超限
        val two = buildZip(listOf(Spec("a", "1".encodeToByteArray()), Spec("b", "2".encodeToByteArray())))
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(two, maxEntries = 1, maxEntryBytes = 100, codec = TestCodec)
        }
        // 单条目大小超限
        val large = buildZip(listOf(Spec("big", ByteArray(20))))
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(large, maxEntries = 10, maxEntryBytes = 10, codec = TestCodec)
        }
        // 非法 UTF-8 条目名
        val badUtf8 = buildZip(listOf(Spec("bad", ByteArray(0), rawNameBytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()))))
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(badUtf8, maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        }
        // 含空字节与重名条目
        val nulName = buildZip(listOf(Spec("a\u0000b", ByteArray(0))))
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(nulName, maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        }
        val dup = buildZip(listOf(Spec("dup", ByteArray(0)), Spec("dup", ByteArray(0))))
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(dup, maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        }
        // 不支持的压缩方式
        val badMethod = buildZip(listOf(Spec("m", ByteArray(1), method = 1)))
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(badMethod, maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        }
        // 本地文件头与中央目录不一致
        val mismatchName = buildZip(listOf(Spec("a.txt", ByteArray(0), localNameOverride = "b.txt".encodeToByteArray())))
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(mismatchName, maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        }
        val mismatchCrc = buildZip(listOf(Spec("a.txt", "abc".encodeToByteArray(), localCrcOverride = 123u)))
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(mismatchCrc, maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        }
        // stored 条目 size != compressed
        val badStored = buildZip(listOf(Spec("s", "abc".encodeToByteArray(), method = 0, declaredSizeOverride = 5)))
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(badStored, maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        }
    }

    @Test
    fun rejectsDirectoryReadCrcMismatchAndSizeOverflow() {
        val dirZip = BoundedZip(buildZip(listOf(Spec("dir/", ByteArray(0)))), maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        assertFailsWith<IllegalArgumentException> { readAll(dirZip, "dir/") }

        val badCrc = BoundedZip(
            buildZip(listOf(Spec("a.txt", "abc".encodeToByteArray(), crcOverride = 999u))),
            maxEntries = 10,
            maxEntryBytes = 100,
            codec = TestCodec,
        )
        assertFailsWith<IllegalArgumentException> { readAll(badCrc, "a.txt") }

        val overflowPayload = "abcdef".encodeToByteArray()
        val overflowZip = BoundedZip(
            buildZip(listOf(Spec("o.txt", overflowPayload, method = 8, declaredSizeOverride = 3))),
            maxEntries = 10,
            maxEntryBytes = 100,
            codec = TestCodec,
        )
        assertFailsWith<IllegalArgumentException> { readAll(overflowZip, "o.txt") }
    }

    @Test
    fun rejectsOverlappingEntrySpans() {
        val zipBytes = buildZip(listOf(Spec("a", "1234".encodeToByteArray()), Spec("b", "5678".encodeToByteArray())))
        // 将第二条中央目录的 local offset 篡改为与第一条重叠
        val directory = readIntLe(zipBytes, zipBytes.size - 22 + 16)
        val firstExtent = 46 + readWordLe(zipBytes, directory + 28) + readWordLe(zipBytes, directory + 30) + readWordLe(zipBytes, directory + 32)
        writeIntLe(zipBytes, directory + firstExtent + 42, 0)
        assertFailsWith<IllegalArgumentException> {
            BoundedZip(zipBytes, maxEntries = 10, maxEntryBytes = 100, codec = TestCodec)
        }
    }

    @Test
    fun selectedZipTextReadsOnlyRequestedEntriesAndValidatesPathsAndUtf8() {
        var inflateCalls = 0
        val countingCodec = object : BoundedZip.Codec {
            override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
                inflateCalls++
                TestCodec.inflateRaw(input, offset, length, emit)
            }

            override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt = TestCodec.crc32(previous, chunk, count)
        }
        val bytes = buildZip(
            listOf(
                Spec("manifest.json", """{"ok":true}""".encodeToByteArray(), method = 8),
                Spec("binary.bin", byteArrayOf(0xFF.toByte(), 0xFE.toByte()), method = 8),
            ),
        )
        val result = selectedZipText(bytes, setOf("manifest.json", "missing.json"), countingCodec)
        assertEquals(mapOf("manifest.json" to """{"ok":true}"""), result)
        assertTrue(inflateCalls == 1, "未选中的条目不应被解压")

        assertFailsWith<IllegalArgumentException> {
            selectedZipText(bytes, setOf("binary.bin"), countingCodec)
        }
        assertFailsWith<IllegalArgumentException> {
            selectedZipText(bytes, setOf("../evil.json"), countingCodec)
        }
        val badArchive = buildZip(listOf(Spec("global/../evil.json", "x".encodeToByteArray())))
        assertFailsWith<IllegalArgumentException> {
            selectedZipText(badArchive, setOf("manifest.json"), countingCodec)
        }
    }

    private fun readAll(zip: BoundedZip, name: String): ByteArray {
        val out = ByteArray(zip.size(name))
        var offset = 0
        zip.read(name) { chunk, count ->
            chunk.copyInto(out, offset, 0, count)
            offset += count
        }
        return out
    }

    private fun buildZip(specs: List<Spec>): ByteArray {
        val locals = mutableListOf<ByteArray>()
        val centrals = mutableListOf<ByteArray>()
        var localOffset = 0
        for (spec in specs) {
            val nameBytes = spec.rawNameBytes ?: spec.name.encodeToByteArray()
            val localNameBytes = spec.localNameOverride ?: nameBytes
            val crc = spec.crcOverride ?: computeCrc32(0u, spec.payload, spec.payload.size)
            val localCrc = spec.localCrcOverride ?: crc
            val declaredSize = spec.declaredSizeOverride ?: spec.payload.size
            val localCompressed = if (spec.flags and 8 != 0) 0 else spec.compressed.size
            val localSize = if (spec.flags and 8 != 0) 0 else declaredSize

            val local = ByteArray(30 + localNameBytes.size + spec.compressed.size)
            writeIntLe(local, 0, 0x04034b50)
            writeWordLe(local, 6, spec.flags)
            writeWordLe(local, 8, spec.method)
            writeIntLe(local, 14, localCrc.toInt())
            writeIntLe(local, 18, localCompressed)
            writeIntLe(local, 22, localSize)
            writeWordLe(local, 26, localNameBytes.size)
            localNameBytes.copyInto(local, 30)
            spec.compressed.copyInto(local, 30 + localNameBytes.size)
            locals += local

            val central = ByteArray(46 + nameBytes.size)
            writeIntLe(central, 0, 0x02014b50)
            writeWordLe(central, 8, spec.flags)
            writeWordLe(central, 10, spec.method)
            writeIntLe(central, 16, crc.toInt())
            writeIntLe(central, 20, spec.compressed.size)
            writeIntLe(central, 24, declaredSize)
            writeWordLe(central, 28, nameBytes.size)
            writeIntLe(central, 42, localOffset)
            nameBytes.copyInto(central, 46)
            centrals += central

            localOffset += local.size
        }
        val centralSize = centrals.sumOf { it.size }
        val eocd = ByteArray(22)
        writeIntLe(eocd, 0, 0x06054b50)
        writeWordLe(eocd, 8, specs.size)
        writeWordLe(eocd, 10, specs.size)
        writeIntLe(eocd, 12, centralSize)
        writeIntLe(eocd, 16, localOffset)

        val out = ByteArray(localOffset + centralSize + eocd.size)
        var cursor = 0
        for (part in locals + centrals + listOf(eocd)) {
            part.copyInto(out, cursor)
            cursor += part.size
        }
        return out
    }

    private fun writeWordLe(buf: ByteArray, at: Int, value: Int) {
        buf[at] = (value and 0xFF).toByte()
        buf[at + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeIntLe(buf: ByteArray, at: Int, value: Int) {
        writeWordLe(buf, at, value and 0xFFFF)
        writeWordLe(buf, at + 2, value ushr 16)
    }

    private fun readWordLe(buf: ByteArray, at: Int): Int =
        (buf[at].toInt() and 0xFF) or ((buf[at + 1].toInt() and 0xFF) shl 8)

    private fun readIntLe(buf: ByteArray, at: Int): Int =
        readWordLe(buf, at) or (readWordLe(buf, at + 2) shl 16)

    companion object {
        private val CRC_TABLE = UIntArray(256) { index ->
            var c = index.toUInt()
            repeat(8) {
                c = if (c and 1u != 0u) (c shr 1) xor 0xEDB88320u else c shr 1
            }
            c
        }

        private fun computeCrc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
            var crc = previous.inv()
            for (i in 0 until count) {
                val idx = (crc xor (chunk[i].toInt() and 0xFF).toUInt()) and 0xFFu
                crc = (crc shr 8) xor CRC_TABLE[idx.toInt()]
            }
            return crc.inv()
        }
    }
}
