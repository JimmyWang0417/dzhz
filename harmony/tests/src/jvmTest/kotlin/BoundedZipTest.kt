package com.xjtu.toolbox.platform

import java.io.ByteArrayOutputStream
import java.util.zip.*
import kotlin.test.*

internal object JvmZipCodec : BoundedZip.Codec {
    override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
        var crc = previous.inv()
        for (i in 0 until count) {
            crc = crc xor chunk[i].toUByte().toUInt()
            repeat(8) {
                val mask = if (crc and 1u != 0u) 0xedb88320u else 0u
                crc = (crc shr 1) xor mask
            }
        }
        return crc.inv()
    }

    override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
        val inflater = Inflater(true)
        try {
            inflater.setInput(input, offset, length)
            val chunk = ByteArray(4096)
            while (!inflater.finished()) {
                val n = inflater.inflate(chunk)
                if (n > 0) emit(chunk, n) else require(inflater.finished())
            }
            require(inflater.remaining == 0)
        } finally { inflater.end() }
    }
}

internal fun testZip(entries: Map<String, ByteArray>, stored: Boolean = false): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        zip.setComment("测试")
        for ((name, data) in entries) {
            zip.putNextEntry(ZipEntry(name).apply {
                if (stored) {
                    method = ZipEntry.STORED
                    size = data.size.toLong()
                    crc = CRC32().apply { update(data) }.value
                }
            })
            zip.write(data)
            zip.closeEntry()
        }
    }
    return out.toByteArray()
}

class BoundedZipTest {
    private val data = ByteArray(131075) { it.toByte() }
    private val files = linkedMapOf("资料/示例" to data, "empty" to byteArrayOf())
    private fun open(bytes: ByteArray) = BoundedZip(bytes, 2, data.size.toLong(), JvmZipCodec)

    @Test fun storedAndDeflatedReadMultipleChunksAndEmptyEntries() {
        for (stored in listOf(false, true)) {
            val zip = open(testZip(files, stored))
            assertEquals(files.keys.toList(), zip.names)
            for ((name, expected) in files) {
                val out = ByteArrayOutputStream()
                zip.read(name) { bytes, n -> out.write(bytes, 0, n) }
                assertContentEquals(expected, out.toByteArray())
            }
        }
    }

    @Test fun truncationBoundsAndLocalNameMismatchFail() {
        val bytes = testZip(files)
        for (n in listOf(0, 1, 22, bytes.size - 1)) assertFailsWith<IllegalArgumentException> { open(bytes.copyOf(n)) }
        assertFailsWith<IllegalArgumentException> { BoundedZip(bytes, 1, data.size.toLong(), JvmZipCodec) }
        assertFailsWith<IllegalArgumentException> { BoundedZip(bytes, 2, 8192, JvmZipCodec) }
        bytes[30] = 65
        assertFailsWith<IllegalArgumentException> { open(bytes) }
    }

    @Test fun badCrcAndExcessOutputFail() {
        val bytes = testZip(mapOf("a" to data), stored = true)
        bytes[31] = 7
        assertFailsWith<IllegalArgumentException> { open(bytes).read("a") { _, _ -> } }
        val compressed = testZip(mapOf("a" to data))
        val central = (0..compressed.size - 4).last { i ->
            compressed[i] == 80.toByte() && compressed[i+1] == 75.toByte() &&
                compressed[i+2] == 1.toByte() && compressed[i+3] == 2.toByte()
        }
        compressed.fill(0, central + 24, central + 28)
        assertFailsWith<IllegalArgumentException> { open(compressed).read("a") { _, _ -> fail() } }
    }
}
