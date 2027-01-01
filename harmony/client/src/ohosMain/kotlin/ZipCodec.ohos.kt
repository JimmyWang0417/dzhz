@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import kotlinx.cinterop.*
import platform.zlib.*

internal object SystemZipCodec : BoundedZip.Codec {
    override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
        require(count in 0..chunk.size)
        if (count == 0) return previous
        return chunk.usePinned {
            platform.zlib.crc32(previous.toULong(), it.addressOf(0).reinterpret(), count.toUInt()).toUInt()
        }
    }

    override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
        require(length > 0 && offset in 0..input.size - length)
        memScoped {
            val stream = alloc<z_stream>()
            stream.zalloc = null
            stream.zfree = null
            stream.opaque = null
            check(inflateInit2_(stream.ptr, -15, zlibVersion(), sizeOf<z_stream>().toInt()) == Z_OK)
            try {
                input.usePinned { source ->
                    stream.next_in = source.addressOf(offset).reinterpret()
                    stream.avail_in = length.toUInt()
                    val buffer = ByteArray(65536)
                    buffer.usePinned { destination ->
                        while (true) {
                            val before = stream.avail_in
                            stream.next_out = destination.addressOf(0).reinterpret()
                            stream.avail_out = buffer.size.toUInt()
                            val result = inflate(stream.ptr, Z_NO_FLUSH)
                            require(result == Z_OK || result == Z_STREAM_END) { "压缩数据无效" }
                            val count = buffer.size - stream.avail_out.toInt()
                            if (count > 0) emit(buffer, count)
                            if (result == Z_STREAM_END) break
                            require(count > 0 || stream.avail_in < before)
                        }
                        require(stream.avail_in == 0u)
                    }
                }
            } finally {
                inflateEnd(stream.ptr)
            }
        }
    }
}
