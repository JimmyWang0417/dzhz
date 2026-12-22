package com.xjtu.toolbox.platform

/** Read-only single-disk ZIP32. No paths are materialized on disk. */
internal class BoundedZip(
    private val bytes: ByteArray,
    maxEntries: Int,
    private val maxEntryBytes: Long,
    private val codec: Codec,
) {
    interface Codec {
        fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit)
        fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt
    }

    private data class Entry(val offset: Int, val length: Int, val size: Int, val method: Int, val crc: UInt)
    private val entries = linkedMapOf<String, Entry>()
    val names get() = entries.keys.toList()
    fun size(name: String): Int = entries.getValue(name).size

    private fun word(at: Int): Int {
        require(at >= 0 && at <= bytes.size - 2)
        return (bytes[at].toInt() and 255) or ((bytes[at + 1].toInt() and 255) shl 8)
    }

    private fun int(at: Int) = word(at) or (word(at + 2) shl 16)

    init {
        val end = (bytes.size - 22 downTo maxOf(0, bytes.size - 22 - 65535)).firstOrNull {
            int(it) == 0x06054b50 && word(it + 20) == bytes.size - it - 22
        } ?: throw IllegalArgumentException("压缩包目录缺失")
        val count = word(end + 10)
        require(int(end + 4) == 0 && word(end + 8) == count && count in 0..maxEntries)
        val directory = int(end + 16)
        require(directory in 0..end && int(end + 12) == end - directory)
        var cursor = directory
        val spans = mutableListOf<IntRange>()
        repeat(count) {
            require(cursor <= end - 46 && int(cursor) == 0x02014b50)
            val flags = word(cursor + 8)
            val method = word(cursor + 10)
            require(flags and 0x080e.inv() == 0 && method in listOf(0, 8))
            val crc = int(cursor + 16).toUInt()
            val compressed = int(cursor + 20)
            val size = int(cursor + 24)
            require(compressed >= 0 && size.toLong() in 0..maxEntryBytes && (method != 0 || size == compressed))
            val nameLength = word(cursor + 28)
            val extent = 46 + nameLength + word(cursor + 30) + word(cursor + 32)
            require(nameLength > 0 && extent <= end - cursor && word(cursor + 34) == 0)
            val name = try {
                bytes.decodeToString(cursor + 46, cursor + 46 + nameLength, throwOnInvalidSequence = true)
            } catch (error: CharacterCodingException) {
                throw IllegalArgumentException("压缩包文件名编码无效", error)
            }
            require('\u0000' !in name && name !in entries)
            val local = int(cursor + 42)
            require(local in 0..directory - 30 && int(local) == 0x04034b50)
            require(word(local + 6) == flags && word(local + 8) == method && word(local + 26) == nameLength)
            if (flags and 8 == 0) {
                require(int(local + 14).toUInt() == crc && int(local + 18) == compressed && int(local + 22) == size)
            }
            val header = 30 + nameLength + word(local + 28)
            require(header <= directory - local && compressed <= directory - local - header)
            require((0 until nameLength).all { bytes[local + 30 + it] == bytes[cursor + 46 + it] })
            val start = local + header
            val span = local until start + compressed
            require(spans.none { span.first <= it.last && it.first <= span.last })
            spans += span
            entries[name] = Entry(start, compressed, size, method, crc)
            cursor += extent
        }
        require(cursor == end)
    }

    fun read(name: String, consume: (ByteArray, Int) -> Unit) {
        val entry = requireNotNull(entries[name])
        require(!name.endsWith('/'))
        var remaining = entry.size
        var crc = 0u
        fun emit(chunk: ByteArray, count: Int) {
            require(count in 1..chunk.size && count <= remaining) { "解压大小超出声明" }
            remaining -= count
            crc = codec.crc32(crc, chunk, count)
            consume(chunk, count)
        }
        if (entry.method == 8) {
            codec.inflateRaw(bytes, entry.offset, entry.length, ::emit)
        } else {
            val buffer = ByteArray(minOf(65536, remaining))
            while (remaining > 0) {
                val offset = entry.offset + (entry.size - remaining)
                val n = minOf(remaining, buffer.size)
                bytes.copyInto(buffer, 0, offset, offset + n)
                emit(buffer, n)
            }
        }
        require(remaining == 0 && crc == entry.crc) { "压缩包条目不完整或已损坏" }
    }
}
