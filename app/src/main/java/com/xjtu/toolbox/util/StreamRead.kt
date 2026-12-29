package com.xjtu.toolbox.util

import java.io.ByteArrayOutputStream
import java.io.InputStream
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 在内存上限内读完 [InputStream]，避免使用仅 API 33 才有的 `InputStream.readNBytes`，
 * 保证 API 31–32（Android 12 / 12L）上不会抛 `NoSuchMethodError`（#750）。
 *
 * 读入过程中累计大小超过 [maximum] 时直接抛出 [IllegalStateException]，不会把超限文件整段读进内存。
 *
 * @param maximum 允许读取的最大字节数（含）
 * @return 读到的全部字节
 */
internal fun readLimitedBytes(input: InputStream, maximum: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var size = 0
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        size += count
        check(size <= maximum) { AppStrings.current.utilFileTooLarge(maximum) }
        out.write(buffer, 0, count)
    }
    return out.toByteArray()
}
