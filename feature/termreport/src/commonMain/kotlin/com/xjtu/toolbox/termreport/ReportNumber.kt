package com.xjtu.toolbox.termreport

/**
 * `String.format` 的跨端版，只认报告里用到的几种：`%.Nf`、`%d`、`%0Nd`、`%s`、`%%`。
 * 小数点固定是「.」，舍入和 JVM 的 `%.Nf` 一样（四舍五入，看的是最短十进制写法）：同一份数据各端写出来的字要一样。
 */
internal fun String.fmt(vararg args: Any?): String {
    val out = StringBuilder(length + 16)
    var next = 0
    var i = 0
    while (i < length) {
        val c = this[i++]
        if (c != '%') {
            out.append(c)
            continue
        }
        if (this[i] == '%') {
            out.append('%')
            i++
            continue
        }
        val from = i
        while (!this[i].isLetter()) i++
        val spec = substring(from, i)
        val arg = args[next++]
        when (this[i++]) {
            'f' -> out.append(fixed((arg as Number).toDouble(), spec.removePrefix(".").toInt()))
            'd' -> out.append((arg as Number).toLong().toString().padStart(spec.ifEmpty { "0" }.toInt(), '0'))
            's' -> out.append(arg)
            else -> error("不认识的格式：$this")
        }
    }
    return out.toString()
}

/** 保留 [digits] 位小数，四舍五入。 */
internal fun fixed(value: Double, digits: Int): String {
    if (!value.isFinite()) return value.toString()
    val negative = value < 0 || 1 / value < 0
    // 最短十进制写法：1234.5、1.0E-4、1.234E7
    val text = value.toString().removePrefix("-")
    val exponent = text.substringAfter('E', "0").toInt()
    val mantissa = text.substringBefore('E')
    val whole = mantissa.substringBefore('.')
    val numbers = whole + mantissa.substringAfter('.', "")
    // 小数点在 numbers 里的位置（可能在最前面之前，也可能在末尾之后）
    val point = whole.length + exponent
    val padded = if (point > 0) numbers.padEnd(point, '0') else "0".repeat(1 - point) + numbers
    val split = maxOf(point, 1)
    val keep = padded.padEnd(split + digits + 1, '0')
    val kept = StringBuilder(keep.substring(0, split + digits))
    if (keep[split + digits] >= '5') {
        var k = kept.lastIndex
        while (k >= 0 && kept[k] == '9') kept[k--] = '0'
        if (k >= 0) kept[k] = kept[k] + 1 else kept.insert(0, '1')
    }
    val cut = kept.length - digits
    val integer = kept.substring(0, cut).trimStart('0').ifEmpty { "0" }
    val body = if (digits == 0) integer else "$integer.${kept.substring(cut)}"
    return if (negative) "-$body" else body
}

/** 按 [key] 累加计数。 */
internal fun <K> MutableMap<K, Int>.add(key: K, count: Int) {
    this[key] = (this[key] ?: 0) + count
}
