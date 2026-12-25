package com.xjtu.toolbox.util

/** File name suggested to a system save dialog. The destination still belongs to the user. */
fun safeDocumentName(name: String): String {
    val clean = name.map {
        if (it.isISOControl() || it in "\\/:*?\"<>|" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069') '_' else it
    }.joinToString("").trim()
    require(clean.isNotEmpty() && clean != "." && clean != "..") { "文件名无效" }
    return clean
}
