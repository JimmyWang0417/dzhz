@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.platform

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.value
import platform.zlib.Z_BEST_COMPRESSION
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.ZLIB_VERSION
import platform.zlib.compress2
import platform.zlib.compressBound
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit_
import platform.zlib.uLongfVar
import platform.zlib.z_stream

/** iOS：系统自带 zlib。`compress2` 出的就是 zlib 封装（带头与 adler32），与 jvm 的 `Deflater(BEST_COMPRESSION)` 同格式。 */
actual fun deflateBytes(raw: ByteArray): ByteArray? = runCatching {
    val bound = compressBound(raw.size.convert()).toInt()
    val dest = ByteArray(bound)
    // 空数组不能 addressOf(0)，给个占位；sourceLen 仍按真实长度传 0
    val src = if (raw.isEmpty()) ByteArray(1) else raw
    memScoped {
        val len = alloc<uLongfVar>()
        len.value = bound.convert()
        val rc = src.usePinned { s ->
            dest.usePinned { d ->
                compress2(d.addressOf(0).reinterpret(), len.ptr, s.addressOf(0).reinterpret(), raw.size.convert(), Z_BEST_COMPRESSION)
            }
        }
        check(rc == Z_OK) { "compress2 失败：$rc" }
        dest.copyOf(len.value.toInt())
    }
}.getOrNull()

/**
 * 语义对齐 jvm：数据损坏返回 null；流被截断给已解出的前缀；产出超过 [maxBytes] 就停（最多多出一块缓冲）。
 */
actual fun inflateBytes(bytes: ByteArray, maxBytes: Int): ByteArray? = runCatching {
    if (bytes.isEmpty()) return@runCatching ByteArray(0)
    memScoped {
        val strm = alloc<z_stream>()
        strm.zalloc = null
        strm.zfree = null
        strm.opaque = null
        strm.next_in = null
        strm.avail_in = 0u
        check(inflateInit_(strm.ptr, ZLIB_VERSION, sizeOf<z_stream>().toInt()) == Z_OK)
        val chunk = 4096
        val buf = allocArray<ByteVar>(chunk)
        var out = ByteArray(0)
        var total = 0
        try {
            bytes.usePinned { pin ->
                strm.next_in = pin.addressOf(0).reinterpret<UByteVar>()
                strm.avail_in = bytes.size.convert()
                while (total <= maxBytes) {
                    strm.next_out = buf.reinterpret<UByteVar>()
                    strm.avail_out = chunk.convert()
                    val rc = inflate(strm.ptr, Z_NO_FLUSH)
                    val produced = chunk - strm.avail_out.toInt()
                    if (produced > 0) {
                        out = out.copyOf(total + produced)
                        buf.readBytes(produced).copyInto(out, total)
                        total += produced
                    }
                    if (rc == Z_STREAM_END) break
                    // 输入耗尽且没有新产出（Z_BUF_ERROR）：截断的流，给前缀；其它非 OK 是坏数据
                    if (rc == Z_BUF_ERROR && produced == 0) break
                    if (rc != Z_OK && rc != Z_BUF_ERROR) error("inflate 失败：$rc")
                }
            }
        } finally {
            inflateEnd(strm.ptr)
        }
        out
    }
}.getOrNull()
