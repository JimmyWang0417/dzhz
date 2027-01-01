package com.xjtu.toolbox.platform

import java.util.zip.Inflater

/** 安卓、桌面、服务端解压用的实现。 */
object JvmZipCodec : BoundedZip.Codec {
    override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
        val inflater = Inflater(true)
        try {
            inflater.setInput(input, offset, length)
            val buffer = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count > 0) emit(buffer, count)
                else if (inflater.needsInput() || inflater.needsDictionary()) break
            }
        } finally {
            inflater.end()
        }
    }

    // java.util.zip.CRC32 不能从上一段的结果接着算，这里查表
    override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
        var crc = previous.toInt().inv()
        for (i in 0 until count) crc = (crc ushr 8) xor TABLE[(crc xor chunk[i].toInt()) and 0xff]
        return crc.inv().toUInt()
    }

    private val TABLE = IntArray(256) { index ->
        var value = index
        repeat(8) { value = if (value and 1 != 0) (value ushr 1) xor 0xEDB88320.toInt() else value ushr 1 }
        value
    }
}
