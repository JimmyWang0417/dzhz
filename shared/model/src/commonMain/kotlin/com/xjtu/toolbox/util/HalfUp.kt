package com.xjtu.toolbox.util

/** 按 APK 的十进制文本做 HALF_UP 舍入，避免先乘 10 的幂丢失临界值。 */
internal fun formatHalfUp(value: Double, places: Int): String {
    require(places > 0)
    val text = value.toString()
    if (!value.isFinite()) return text
    val sign = if (text.startsWith('-')) "-" else ""
    val unsigned = text.removePrefix("-")
    val exponentIndex = unsigned.indexOf('e', ignoreCase = true)
    val mantissa = if (exponentIndex < 0) unsigned else unsigned.substring(0, exponentIndex)
    val exponent = if (exponentIndex < 0) 0 else unsigned.substring(exponentIndex + 1).toInt()
    val point = mantissa.indexOf('.').takeIf { it >= 0 } ?: mantissa.length
    val digits = mantissa.replace(".", "")
    val cut = point + exponent + places
    if (cut < 0) return "${sign}0." + "0".repeat(places)

    // 多留一位进位，避免用整数承载任意大小的数值。
    val scaled = ("0" + digits.take(cut).padEnd(cut, '0')).toCharArray()
    if ((digits.getOrNull(cut) ?: '0') >= '5') {
        var index = scaled.lastIndex
        while (scaled[index] == '9') {
            scaled[index] = '0'
            index--
        }
        scaled[index]++
    }
    val rounded = scaled.concatToString().trimStart('0').padStart(places + 1, '0')
    return "$sign${rounded.dropLast(places)}.${rounded.takeLast(places)}"
}
