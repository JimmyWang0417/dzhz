package com.xjtu.toolbox.util

private val WHITESPACE_RUN = Regex("\\s+")

/**
 * 把连续空白（含换行、制表符）折成一个空格，并去掉首尾空白。
 * 摘要、标题、日志里那句 `replace(Regex("\\s+"), " ").trim()` 都用这一份（正则只编译一次）。
 */
fun String.collapseWhitespace(): String = replace(WHITESPACE_RUN, " ").trim()
