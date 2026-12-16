package com.xjtu.toolbox.util

private val HEX_DIGITS = "0123456789abcdef".toCharArray()

/**
 * 字节转小写十六进制（每字节两位，负字节按无符号算：`-1` → `ff`）。
 * 摘要、指纹、随机令牌都用这一份，别再各写一遍 `joinToString { "%02x".format(it) }`
 * ——`String.format` 只有 JVM 有，这一份三端通用。
 */
fun ByteArray.toHex(): String {
    val out = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xff
        out[i * 2] = HEX_DIGITS[v ushr 4]
        out[i * 2 + 1] = HEX_DIGITS[v and 0x0f]
    }
    return out.concatToString()
}
