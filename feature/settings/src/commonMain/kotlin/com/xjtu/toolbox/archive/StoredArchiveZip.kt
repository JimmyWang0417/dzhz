package com.xjtu.toolbox.archive

/** Small UTF-8 text archives. ZIP method 0 matches the web exporter, no codec or temp directory needed. */
object StoredArchiveZip {
    const val MAX_TEXT_BYTES = 2 * 1024 * 1024

    private val crcTable = IntArray(256) { seed ->
        var value = seed
        repeat(8) { value = (value ushr 1) xor (if (value and 1 == 1) 0xedb88320.toInt() else 0) }
        value
    }

    private class Entry(val name: ByteArray, val data: ByteArray) {
        val crc = data.fold(-1) { crc, b -> (crc ushr 8) xor crcTable[(crc xor b.toInt()) and 255] }.inv()
        var offset = 0
    }

    fun encode(files: Map<String, String>): ByteArray {
        require(files.size in 1..2000)
        var remaining = MAX_TEXT_BYTES
        val entries = files.map { (path, text) ->
            require(ArchivePaths.isSafeRelativePath(path) && path.length <= 1024 && text.length <= remaining)
            val data = text.encodeToByteArray(throwOnInvalidSequence = true)
            remaining -= data.size
            require(remaining >= 0)
            Entry(path.encodeToByteArray(throwOnInvalidSequence = true), data)
        }
        val bytes = ByteArray(22 + entries.sumOf { 30 + 46 + 2 * it.name.size + it.data.size })
        var pos = 0
        fun short(n: Int) {
            bytes[pos++] = n.toByte()
            bytes[pos++] = (n ushr 8).toByte()
        }
        fun int(n: Int) { short(n); short(n ushr 16) }
        fun copy(value: ByteArray) { value.copyInto(bytes, pos); pos += value.size }
        fun header(e: Entry) {
            short(20); short(0x800); short(0) // ZIP 2.0, UTF-8, stored
            short(0); short(33) // DOS 1980-01-01
            int(e.crc); int(e.data.size); int(e.data.size)
            short(e.name.size); short(0)
        }
        for (e in entries) {
            e.offset = pos
            int(0x04034b50); header(e); copy(e.name); copy(e.data)
        }
        val start = pos
        for (e in entries) {
            int(0x02014b50); short(20); header(e)
            short(0); short(0); short(0); int(0); int(e.offset); copy(e.name)
        }
        val size = pos - start
        int(0x06054b50); short(0); short(0); short(entries.size); short(entries.size)
        int(size); int(start); short(0)
        check(pos == bytes.size)
        return bytes
    }
}
