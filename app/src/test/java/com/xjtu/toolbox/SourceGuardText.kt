package com.xjtu.toolbox

/** 把字符串和注释替换成空格（保留换行），扫源码的检查测试用它，免得注释、文案里的内容被当成代码。 */
internal fun stripStringsAndComments(src: String): String {
    val out = StringBuilder(src.length)
    var i = 0
    fun blank(until: Int) {
        while (i < until && i < src.length) {
            out.append(if (src[i] == '\n') '\n' else ' ')
            i++
        }
    }
    while (i < src.length) {
        when {
            src.startsWith("//", i) -> blank(src.indexOf('\n', i).let { if (it < 0) src.length else it })
            src.startsWith("/*", i) -> blank(src.indexOf("*/", i + 2).let { if (it < 0) src.length else it + 2 })
            src.startsWith("\"\"\"", i) -> blank(src.indexOf("\"\"\"", i + 3).let { if (it < 0) src.length else it + 3 })
            src[i] == '"' -> blank(stringEnd(src, i))
            src[i] == '\'' -> blank(src.indexOf('\'', if (src.getOrNull(i + 1) == '\\') i + 3 else i + 2).let { if (it < 0) src.length else it + 1 })
            else -> { out.append(src[i]); i++ }
        }
    }
    return out.toString()
}

/** 普通字符串的结束位置（含结尾引号），跳过转义和 `${…}` 模板里嵌套的字符串。 */
private fun stringEnd(src: String, start: Int): Int {
    var i = start + 1
    while (i < src.length) {
        when {
            src[i] == '\\' -> i += 2
            src.startsWith("\${", i) -> {
                var depth = 1
                i += 2
                while (i < src.length && depth > 0) {
                    when (src[i]) {
                        '{' -> depth++
                        '}' -> depth--
                        '"' -> { i = stringEnd(src, i) - 1 }
                    }
                    i++
                }
            }
            src[i] == '"' -> return i + 1
            else -> i++
        }
    }
    return src.length
}
