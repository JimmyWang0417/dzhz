package com.xjtu.toolbox.zyxf

internal fun isHtmlDisguisedAsFile(
    mime: String,
    disposition: String?,
    bytes: ByteArray,
): Boolean {
    val disp = disposition.orEmpty()
    if (disp.contains("attachment", ignoreCase = true) ||
        disp.contains("filename", ignoreCase = true)
    ) {
        return false
    }
    if (mime.contains("text/html", ignoreCase = true) ||
        mime.contains("application/xhtml", ignoreCase = true)
    ) {
        return true
    }
    val head = bytes.decodeToString(endIndex = minOf(bytes.size, 256)).trimStart()
        .lowercase()
    return head.startsWith("<!doctype html") || head.startsWith("<html")
}
