package com.xjtu.toolbox.ios

import com.xjtu.toolbox.archive.ArchivePaths
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_FINISH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.crc32
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream
import com.xjtu.toolbox.ios.l10n.IosStrings

private const val LOCAL_HEADER = 0x04034b50
private const val CENTRAL_HEADER = 0x02014b50
private const val END_RECORD = 0x06054b50
private const val UTF8_NAMES = 0x0800
private const val STORED = 0
private const val DEFLATED = 8

/** 1980-01-01：时间固定，同一份数据导出两次字节才会一样。 */
private const val FIXED_DATE = 0x0021

/**
 * 数据存档的 zip 读写，规则与安卓、桌面的 `ArchiveIo` 一致：写的时候不压缩、时间固定；
 * 读的时候限制条目数和解压总大小，拒绝越出目录的路径。
 */
internal object IosZip {
    private const val MAX_ENTRIES = 2_000
    const val MAX_TOTAL_BYTES = 64 * 1024 * 1024

    fun encode(entries: Map<String, ByteArray>): ByteArray {
        require(entries.size <= 0xFFFF) { IosStrings.current.zipTooManyEntriesExport }
        val files = entries.map { (path, data) ->
            require(ArchivePaths.isSafeRelativePath(path)) { IosStrings.current.zipIllegalPathExport(path) }
            val name = path.encodeToByteArray()
            require(name.size <= 0xFFFF) { IosStrings.current.zipFilenameTooLong(path) }
            Triple(name, data, checksum(data))
        }
        val total = 22L + files.sumOf { (name, data, _) -> 76L + 2L * name.size + data.size }
        require(total <= Int.MAX_VALUE) { IosStrings.current.zipArchiveTooLarge }
        val out = Writer(total.toInt())
        val offsets = files.map { (name, data, crc) ->
            out.position.also {
                out.int(LOCAL_HEADER)
                out.fields(name, data, crc)
                out.bytes(name)
                out.bytes(data)
            }
        }
        val directory = out.position
        files.forEachIndexed { index, (name, data, crc) ->
            out.int(CENTRAL_HEADER)
            out.short(20)
            out.fields(name, data, crc)
            // 注释长度、磁盘号、内部属性、外部属性
            out.short(0)
            out.short(0)
            out.short(0)
            out.int(0)
            out.int(offsets[index])
            out.bytes(name)
        }
        val directorySize = out.position - directory
        out.int(END_RECORD)
        out.short(0)
        out.short(0)
        out.short(files.size)
        out.short(files.size)
        out.int(directorySize)
        out.int(directory)
        out.short(0)
        return out.finish()
    }

    /** 解不开、超限、路径不对都抛 [IllegalArgumentException]，消息可以直接给用户看。 */
    fun decode(zip: ByteArray): Map<String, ByteArray> {
        val end = endRecord(zip)
        val count = zip.short(end + 10)
        require(count <= MAX_ENTRIES) { IosStrings.current.zipTooManyEntries }
        val out = linkedMapOf<String, ByteArray>()
        var total = 0L
        var at = zip.offset(end + 16)
        repeat(count) {
            // 以目录区为准：别的端用流式写法，文件头里的大小是 0
            require(at.toLong() + 46 <= zip.size && zip.int(at) == CENTRAL_HEADER) { BROKEN }
            val flags = zip.short(at + 8)
            val method = zip.short(at + 10)
            val crc = zip.int(at + 16)
            val packed = zip.offset(at + 20)
            val size = zip.offset(at + 24)
            val nameSize = zip.short(at + 28)
            val header = zip.offset(at + 42)
            val next = at.toLong() + 46 + nameSize + zip.short(at + 30) + zip.short(at + 32)
            require(next <= zip.size) { BROKEN }
            val name = zip.decodeToString(at + 46, at + 46 + nameSize)
            at = next.toInt()

            total += size
            require(total <= MAX_TOTAL_BYTES) { IosStrings.current.zipDecompressedTooLarge }
            require(flags and 1 == 0) { IosStrings.current.zipEncryptedUnsupported }
            require(ArchivePaths.isSafeRelativePath(name.removeSuffix("/"))) { IosStrings.current.zipIllegalPath }
            // 在电脑上重新打过包的会带这些
            if (name.endsWith('/') || name.startsWith("__MACOSX/") || name.endsWith(".DS_Store")) return@repeat

            require(header.toLong() + 30 <= zip.size && zip.int(header) == LOCAL_HEADER) { BROKEN }
            val start = header.toLong() + 30 + zip.short(header + 26) + zip.short(header + 28)
            require(start + packed <= zip.size) { BROKEN }
            val data = when (method) {
                STORED -> {
                    require(packed == size) { BROKEN }
                    zip.copyOfRange(start.toInt(), start.toInt() + size)
                }
                DEFLATED -> inflateRaw(zip, start.toInt(), packed, size)
                else -> throw IllegalArgumentException(IosStrings.current.zipCompressionUnsupported)
            }
            require(checksum(data) == crc) { BROKEN }
            require(out.put(name, data) == null) { IosStrings.current.zipDuplicateFilename }
        }
        return out
    }

    /** 末尾记录后面可能跟着注释，从后往前找。 */
    private fun endRecord(zip: ByteArray): Int {
        val last = zip.size - 22
        for (at in last downTo maxOf(0, last - 0xFFFF)) {
            if (zip.int(at) == END_RECORD && at + 22 + zip.short(at + 20) == zip.size) return at
        }
        throw IllegalArgumentException(IosStrings.current.zipInvalid)
    }

    private val BROKEN: String get() = IosStrings.current.agentZipCorrupted

    private fun ByteArray.short(at: Int): Int = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

    private fun ByteArray.int(at: Int): Int = short(at) or (short(at + 2) shl 16)

    /** 大小和位置。2 GB 以上（含 zip64 的占位值）是负数，一律不收。 */
    private fun ByteArray.offset(at: Int): Int = int(at).also { require(it >= 0) { IosStrings.current.zipTooLarge } }

    private fun checksum(data: ByteArray): Int =
        if (data.isEmpty()) 0
        else data.usePinned { crc32(0uL, it.addressOf(0).reinterpret<UByteVar>(), data.size.toUInt()) }.toInt()

    /** 不带 zlib 头的 deflate。多给一个字节的空位：声明的大小是假的时候会解出更多，据此认出来。 */
    private fun inflateRaw(source: ByteArray, start: Int, packed: Int, size: Int): ByteArray {
        require(packed > 0) { BROKEN }
        val out = ByteArray(size + 1)
        val produced = memScoped {
            val stream = alloc<z_stream>()
            stream.zalloc = null
            stream.zfree = null
            stream.opaque = null
            stream.next_in = null
            stream.avail_in = 0u
            check(inflateInit2_(stream.ptr, -15, ZLIB_VERSION, sizeOf<z_stream>().toInt()) == Z_OK) { IosStrings.current.zipDecompressFailed }
            try {
                source.usePinned { input ->
                    out.usePinned { output ->
                        stream.next_in = input.addressOf(start).reinterpret<UByteVar>()
                        stream.avail_in = packed.toUInt()
                        stream.next_out = output.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_out = out.size.toUInt()
                        require(inflate(stream.ptr, Z_FINISH) == Z_STREAM_END) { BROKEN }
                        out.size - stream.avail_out.toInt()
                    }
                }
            } finally {
                inflateEnd(stream.ptr)
            }
        }
        require(produced == size) { BROKEN }
        return out.copyOf(size)
    }

    private class Writer(size: Int) {
        private val buffer = ByteArray(size)
        var position = 0
            private set

        fun short(value: Int) {
            buffer[position++] = value.toByte()
            buffer[position++] = (value ushr 8).toByte()
        }

        fun int(value: Int) {
            short(value)
            short(value ushr 16)
        }

        fun bytes(value: ByteArray) {
            value.copyInto(buffer, position)
            position += value.size
        }

        /** 文件头和目录区共有的那一段。 */
        fun fields(name: ByteArray, data: ByteArray, crc: Int) {
            short(20)
            short(UTF8_NAMES)
            short(STORED)
            short(0)
            short(FIXED_DATE)
            int(crc)
            int(data.size)
            int(data.size)
            short(name.size)
            short(0)
        }

        fun finish(): ByteArray {
            check(position == buffer.size)
            return buffer
        }
    }
}
