package com.xjtu.toolbox.termreport

import kotlin.math.abs

private val field = Regex("""%(\.[012]f|02d|d|s|%)""")

/** Formats the fixed decimal fields used by report prose and SVG in both mobile builds. */
internal fun String.formatReportFields(vararg values: Any?): String {
    var index = 0
    val output = field.replace(this) { match ->
        val kind = match.groupValues[1]
        if (kind == "%") return@replace "%"
        val value = values[index++]
        when (kind) {
            "s", "d" -> value.toString()
            "02d" -> value.toString().padStart(2, '0')
            else -> reportDecimal((value as Number).toDouble(), kind[1].digitToInt())
        }
    }
    check(index == values.size)
    return output
}

internal fun reportDecimal(value: Double, places: Int): String {
    require(places in 0..2)
    if (!value.isFinite()) return value.toString()

    val decimal = abs(value).toString().uppercase()
    val scientific = decimal.substringBefore('E')
    val exponent = decimal.substringAfter('E', "").toIntOrNull() ?: 0
    val point = scientific.substringBefore('.').length + exponent
    val digits = scientific.replace(".", "")
    val whole = if (point <= 0) "0" else digits.take(point).padEnd(point, '0')
    val fraction = buildString {
        repeat(places) { offset -> append(digits.getOrNull(point + offset) ?: '0') }
    }
    val rounded = (whole + fraction).toCharArray()
    var carry = (digits.getOrNull(point + places) ?: '0') >= '5'
    for (index in rounded.indices.reversed()) {
        if (!carry) break
        if (rounded[index] == '9') rounded[index] = '0'
        else {
            rounded[index]++
            carry = false
        }
    }
    val result = (if (carry) "1" else "") + rounded.concatToString()
    val sign = if (value.toBits() < 0) "-" else ""
    return if (places == 0) sign + result
    else sign + result.dropLast(places) + "." + result.takeLast(places)
}
