package com.xjtu.toolbox.platform

/** 只读单盘 ZIP32 解析器；不在磁盘上落地任何路径。 */
class BoundedZip(
    private val bytes: ByteArray,
    maxEntries: Int,
    private val maxEntryBytes: Long,
    private val codec: Codec,
) {
    /** 由平台侧提供的 raw deflate 解压与 CRC32 计算实现。 */
    interface Codec {
        fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit)
        fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt
    }

    private data class Entry(val offset: Int, val length: Int, val size: Int, val method: Int, val crc: UInt)

    private data class EndDirectory(val directory: Int, val end: Int, val count: Int)

    private data class CentralHeader(
        val flags: Int,
        val method: Int,
        val crc: UInt,
        val compressed: Int,
        val size: Int,
        val nameLength: Int,
        val extent: Int,
        val localOffset: Int,
    )

    private val entries = linkedMapOf<String, Entry>()

    /** 压缩包目录中的所有条目名称（保持目录顺序）。 */
    val names: List<String> get() = entries.keys.toList()

    /** 返回条目 [name] 声明的解压后字节数。 */
    fun size(name: String): Int = entries.getValue(name).size

    private fun word(at: Int): Int {
        require(at >= 0 && at <= bytes.size - 2)
        return (bytes[at].toInt() and 255) or ((bytes[at + 1].toInt() and 255) shl 8)
    }

    private fun int(at: Int): Int = word(at) or (word(at + 2) shl 16)

    init {
        val dir = locateEndDirectory(maxEntries)
        var cursor = dir.directory
        val spans = mutableListOf<IntRange>()
        repeat(dir.count) {
            cursor += parseCentralEntry(cursor, dir, spans)
        }
        require(cursor == dir.end)
    }

    /** 定位并校验中央目录结束记录（EOCD）。 */
    private fun locateEndDirectory(maxEntries: Int): EndDirectory {
        val end = (bytes.size - EOCD_MIN_SIZE downTo maxOf(0, bytes.size - EOCD_MIN_SIZE - MAX_COMMENT_SIZE)).firstOrNull {
            int(it) == EOCD_SIGNATURE && word(it + 20) == bytes.size - it - EOCD_MIN_SIZE
        } ?: throw IllegalArgumentException("压缩包目录缺失")
        val count = word(end + 10)
        require(int(end + 4) == 0 && word(end + 8) == count && count in 0..maxEntries)
        val directory = int(end + 16)
        require(directory in 0..end && int(end + 12) == end - directory)
        return EndDirectory(directory, end, count)
    }

    /** 解析并校验单条中央目录项，登记到 [entries] 后返回该项占用的字节长度。 */
    private fun parseCentralEntry(cursor: Int, dir: EndDirectory, spans: MutableList<IntRange>): Int {
        val header = readCentralHeader(cursor, dir.end)
        val name = decodeEntryName(cursor + 46, header.nameLength)
        require('\u0000' !in name && name !in entries)
        val dataStart = validateLocalHeader(dir.directory, cursor, header)
        val span = header.localOffset until dataStart + header.compressed
        require(spans.none { span.first <= it.last && it.first <= span.last })
        spans += span
        entries[name] = Entry(dataStart, header.compressed, header.size, header.method, header.crc)
        return header.extent
    }

    /** 读取并校验中央目录固定字段及边界。 */
    private fun readCentralHeader(cursor: Int, end: Int): CentralHeader {
        require(cursor <= end - CENTRAL_HEADER_SIZE && int(cursor) == CENTRAL_SIGNATURE)
        val flags = word(cursor + 8)
        val method = word(cursor + 10)
        require(flags and ALLOWED_FLAGS_MASK.inv() == 0 && method in SUPPORTED_METHODS)
        val crc = int(cursor + 16).toUInt()
        val compressed = int(cursor + 20)
        val size = int(cursor + 24)
        require(compressed >= 0 && size.toLong() in 0..maxEntryBytes && (method != METHOD_STORED || size == compressed))
        val nameLength = word(cursor + 28)
        val extent = CENTRAL_HEADER_SIZE + nameLength + word(cursor + 30) + word(cursor + 32)
        require(nameLength > 0 && extent <= end - cursor && word(cursor + 34) == 0)
        return CentralHeader(flags, method, crc, compressed, size, nameLength, extent, int(cursor + 42))
    }

    /** 按严格 UTF-8 解码条目名。 */
    private fun decodeEntryName(offset: Int, length: Int): String = try {
        bytes.decodeToString(offset, offset + length, throwOnInvalidSequence = true)
    } catch (error: CharacterCodingException) {
        throw IllegalArgumentException("压缩包文件名编码无效", error)
    }

    /** 校验本地文件头与中央目录一致性，返回条目数据起始偏移。 */
    private fun validateLocalHeader(directory: Int, centralCursor: Int, header: CentralHeader): Int {
        val local = header.localOffset
        require(local in 0..directory - LOCAL_HEADER_SIZE && int(local) == LOCAL_SIGNATURE)
        require(word(local + 6) == header.flags && word(local + 8) == header.method && word(local + 26) == header.nameLength)
        if (header.flags and FLAG_DATA_DESCRIPTOR == 0) {
            require(int(local + 14).toUInt() == header.crc && int(local + 18) == header.compressed && int(local + 22) == header.size)
        }
        val headerSize = LOCAL_HEADER_SIZE + header.nameLength + word(local + 28)
        require(headerSize <= directory - local && header.compressed <= directory - local - headerSize)
        require((0 until header.nameLength).all { bytes[local + LOCAL_HEADER_SIZE + it] == bytes[centralCursor + CENTRAL_HEADER_SIZE + it] })
        return local + headerSize
    }

    /** 读取条目 [name] 的解压内容，校验声明大小与 CRC32 后流式交给 [consume]。 */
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
        if (entry.method == METHOD_DEFLATE) {
            codec.inflateRaw(bytes, entry.offset, entry.length, ::emit)
        } else {
            readStored(entry, ::emit)
        }
        require(remaining == 0 && crc == entry.crc) { "压缩包条目不完整或已损坏" }
    }

    /** 分块输出未压缩（stored）条目数据。 */
    private fun readStored(entry: Entry, emit: (ByteArray, Int) -> Unit) {
        var remaining = entry.size
        val buffer = ByteArray(minOf(COPY_BUFFER_SIZE, remaining))
        while (remaining > 0) {
            val offset = entry.offset + (entry.size - remaining)
            val count = minOf(remaining, buffer.size)
            bytes.copyInto(buffer, 0, offset, offset + count)
            emit(buffer, count)
            remaining -= count
        }
    }

    private companion object {
        const val EOCD_SIGNATURE = 0x06054b50
        const val CENTRAL_SIGNATURE = 0x02014b50
        const val LOCAL_SIGNATURE = 0x04034b50
        const val EOCD_MIN_SIZE = 22
        const val CENTRAL_HEADER_SIZE = 46
        const val LOCAL_HEADER_SIZE = 30
        const val MAX_COMMENT_SIZE = 65535
        const val ALLOWED_FLAGS_MASK = 0x080e
        const val FLAG_DATA_DESCRIPTOR = 8
        const val METHOD_STORED = 0
        const val METHOD_DEFLATE = 8
        val SUPPORTED_METHODS = listOf(METHOD_STORED, METHOD_DEFLATE)
        const val COPY_BUFFER_SIZE = 65536
    }
}
