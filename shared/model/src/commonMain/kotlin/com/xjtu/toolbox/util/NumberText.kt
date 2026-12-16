package com.xjtu.toolbox.util

import kotlin.math.abs
import kotlin.math.round

/**
 * `"%.${digits}f".format(value)` 的跨端近似实现，小数部分补零；`digits` 夹在 0..8。
 * 舍入是 `kotlin.math.round(abs(value) * 10^digits)`，恰好一半时取偶（0.125 → "0.12"），
 * 不是 `String.format` 的 HALF_UP。NaN / Infinity 原样 `toString()`。
 */
fun formatFixed(value: Double, digits: Int): String {
    if (!value.isFinite()) return value.toString()
    val safeDigits = digits.coerceIn(0, 8)
    var factor = 1L
    repeat(safeDigits) { factor *= 10L }
    val negative = value < 0
    val scaled = round(abs(value) * factor).toLong()
    val whole = scaled / factor
    if (safeDigits == 0) return if (negative) "-$whole" else "$whole"
    val frac = (scaled % factor).toString().padStart(safeDigits, '0')
    return if (negative) "-$whole.$frac" else "$whole.$frac"
}

/** [formatFixed] 的 `Float` 重载（屏上的回调收的就是 `Float`）。 */
fun formatFixed(value: Float, digits: Int): String = formatFixed(value.toDouble(), digits)

/**
 * 文件大小的唯一写法：`512 B`、`900 KB`、`12.3 MB`、`1.49 GB`。下载管理、思源附件与回放、资料站、插件、缓存都用它，
 * 别再各写一份（以前有的 GB 档出一长串小数，有的 MB 档没单位）。
 */
fun formatByteSize(bytes: Long): String {
    val kb = 1024L
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes < kb -> "${bytes.coerceAtLeast(0)} B"
        bytes < mb -> "${bytes / kb} KB"
        bytes < gb -> "${formatFixed(bytes.toDouble() / mb, 1)} MB"
        else -> "${formatFixed(bytes.toDouble() / gb, 2)} GB"
    }
}

/** `%02d` 的跨端等价实现。 */
fun formatTwoDigits(value: Int): String = value.toString().padStart(2, '0')
